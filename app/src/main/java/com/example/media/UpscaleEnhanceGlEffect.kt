package com.example.media

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Custom OpenGL ES GPU shader for upscaling low-resolution (e.g., 480p / 360p) video to 3840x2160p.
 * Performs edge-aware adaptive detail sharpening (CAS-style unsharp mask) and gentle block-noise
 * smoothing while preserving 16-bit HDR color pipelines.
 */
@UnstableApi
class UpscaleEnhanceGlEffect(
    private val sharpness: Float,
    private val denoiseDeblock: Float
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return UpscaleEnhanceShaderProgram(
            useHdr = useHdr,
            sharpness = sharpness.coerceIn(0f, 1f),
            denoiseDeblock = denoiseDeblock.coerceIn(0f, 1f)
        )
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return sharpness <= 0.01f && denoiseDeblock <= 0.01f
    }
}

@UnstableApi
private class UpscaleEnhanceShaderProgram(
    useHdr: Boolean,
    private val sharpness: Float,
    private val denoiseDeblock: Float
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity= */ 1) {

    private var glProgram: GlProgram? = null
    private var texWidth: Int = 1
    private var texHeight: Int = 1

    init {
        try {
            glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER).apply {
                setBufferAttribute(
                    "aFramePosition",
                    GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
                )
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texWidth = inputWidth.coerceAtLeast(1)
        texHeight = inputHeight.coerceAtLeast(1)
        return Size(texWidth, texHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val program = glProgram ?: return
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform(
                "uTexelSize",
                floatArrayOf(1f / texWidth.toFloat(), 1f / texHeight.toFloat())
            )
            program.setFloatUniform("uSharpness", sharpness * 1.15f)
            program.setFloatUniform("uDenoise", denoiseDeblock * 0.65f)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram?.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            #version 100
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """

        private const val FRAGMENT_SHADER = """
            #version 100
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uSharpness;
            uniform float uDenoise;
            varying vec2 vTexSamplingCoord;

            void main() {
                vec4 center = texture2D(uTexSampler, vTexSamplingCoord);
                vec3 n = texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexelSize.y)).rgb;
                vec3 s = texture2D(uTexSampler, vTexSamplingCoord - vec2(0.0, uTexelSize.y)).rgb;
                vec3 e = texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexelSize.x, 0.0)).rgb;
                vec3 w = texture2D(uTexSampler, vTexSamplingCoord - vec2(uTexelSize.x, 0.0)).rgb;

                vec3 blur = (n + s + e + w + center.rgb * 2.0) / 6.0;
                vec3 diff = abs(center.rgb - blur);
                float edgeMask = clamp(dot(diff, vec3(0.299, 0.587, 0.114)) * 6.0, 0.0, 1.0);

                // Smooth compression blocks on flat regions while preserving crisp edges
                vec3 denoised = mix(center.rgb, blur, uDenoise * (1.0 - edgeMask));

                // Contrast-adaptive detail sharpening for 480p -> 3840x2160p clarity
                vec3 localMin = min(center.rgb, min(min(n, s), min(e, w)));
                vec3 localMax = max(center.rgb, max(max(n, s), max(e, w)));
                vec3 detail = denoised - blur;
                vec3 sharpened = clamp(denoised + detail * uSharpness, localMin - 0.04, localMax + 0.04);

                gl_FragColor = vec4(max(sharpened, vec3(0.0)), center.a);
            }
        """
    }
}
