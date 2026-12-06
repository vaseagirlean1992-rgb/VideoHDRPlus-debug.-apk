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
import kotlin.math.abs

/**
 * Single-pass GPU GLSL shader that fuses:
 * 1) Contrast-adaptive 4K detail sharpening & deblock/denoise (optional)
 * 2) HDR+ dynamic range tone-mapping (clean shadow detail recovery + highlight rolloff + selective vibrance)
 * 3) Brightness, contrast, saturation, and RGB white balance
 * Uses `highp` fragment precision and HDR-linear-safe pivots when `useHdr == true` (10-bit PQ/HLG).
 */
@UnstableApi
class UpscaleEnhanceGlEffect(
    private val sharpness: Float,
    private val denoiseDeblock: Float,
    private val hdrPopGain: Float = 0f,
    private val brightness: Float = 0f,
    private val contrast: Float = 0f,
    private val saturationOffset: Float = 0f,
    private val redScale: Float = 1f,
    private val greenScale: Float = 1f,
    private val blueScale: Float = 1f
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return UpscaleEnhanceShaderProgram(
            useHdr = useHdr,
            sharpness = sharpness.coerceIn(0f, 1f),
            denoiseDeblock = denoiseDeblock.coerceIn(0f, 1f),
            hdrPopGain = hdrPopGain.coerceIn(0f, 1f),
            brightness = brightness.coerceIn(-0.65f, 0.65f),
            contrast = contrast.coerceIn(-0.65f, 0.65f),
            saturationFactor = (1f + saturationOffset / 100f).coerceIn(0f, 2f),
            redScale = redScale.coerceIn(0.4f, 1.8f),
            greenScale = greenScale.coerceIn(0.4f, 1.8f),
            blueScale = blueScale.coerceIn(0.4f, 1.8f)
        )
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return sharpness <= 0.01f &&
            denoiseDeblock <= 0.01f &&
            hdrPopGain <= 0.01f &&
            abs(brightness) <= 0.005f &&
            abs(contrast) <= 0.005f &&
            abs(saturationOffset) <= 0.5f &&
            abs(redScale - 1f) <= 0.005f &&
            abs(greenScale - 1f) <= 0.005f &&
            abs(blueScale - 1f) <= 0.005f
    }
}

@UnstableApi
private class UpscaleEnhanceShaderProgram(
    private val useHdr: Boolean,
    private val sharpness: Float,
    private val denoiseDeblock: Float,
    private val hdrPopGain: Float,
    private val brightness: Float,
    private val contrast: Float,
    private val saturationFactor: Float,
    private val redScale: Float,
    private val greenScale: Float,
    private val blueScale: Float
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity= */ 1) {

    private var glProgram: GlProgram? = null
    private var texWidth: Int = 1
    private var texHeight: Int = 1

    private val enableDetail: Float = if (sharpness > 0.01f || denoiseDeblock > 0.01f) 1f else 0f
    private val contrastFactor: Float = ((1f + contrast) / (1f - contrast).coerceAtLeast(0.25f)).coerceIn(0.35f, 2.5f)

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
            program.setFloatUniform("uEnableDetail", enableDetail)
            program.setFloatUniform("uSharpness", sharpness * 1.18f)
            program.setFloatUniform("uDenoise", denoiseDeblock * 0.65f)
            program.setFloatUniform("uHdrPop", hdrPopGain)
            program.setFloatUniform("uIsHdrInput", if (useHdr) 1f else 0f)
            program.setFloatUniform("uBrightness", brightness)
            program.setFloatUniform("uContrastFactor", contrastFactor)
            program.setFloatUniform("uSaturation", saturationFactor)
            program.setFloatsUniform("uRgbScale", floatArrayOf(redScale, greenScale, blueScale))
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
            uniform float uEnableDetail;
            uniform float uSharpness;
            uniform float uDenoise;
            uniform float uHdrPop;
            uniform float uIsHdrInput;
            uniform float uBrightness;
            uniform float uContrastFactor;
            uniform float uSaturation;
            uniform vec3 uRgbScale;
            varying highp vec2 vTexSamplingCoord;

            void main() {
                vec4 center = texture2D(uTexSampler, vTexSamplingCoord);
                vec3 rgb = max(center.rgb, vec3(0.0));

                if (uEnableDetail > 0.5) {
                    vec3 n = texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexelSize.y)).rgb;
                    vec3 s = texture2D(uTexSampler, vTexSamplingCoord - vec2(0.0, uTexelSize.y)).rgb;
                    vec3 e = texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexelSize.x, 0.0)).rgb;
                    vec3 w = texture2D(uTexSampler, vTexSamplingCoord - vec2(uTexelSize.x, 0.0)).rgb;

                    vec3 blur = (n + s + e + w + rgb * 2.0) / 6.0;
                    vec3 diff = abs(rgb - blur);
                    float edgeMask = clamp(dot(diff, vec3(0.299, 0.587, 0.114)) * 6.0, 0.0, 1.0);
                    vec3 denoised = mix(rgb, blur, uDenoise * (1.0 - edgeMask));

                    vec3 localMin = min(rgb, min(min(n, s), min(e, w)));
                    vec3 localMax = max(rgb, max(max(n, s), max(e, w)));
                    vec3 detail = denoised - blur;
                    rgb = clamp(denoised + detail * uSharpness, localMin - 0.04, localMax + 0.04);
                }

                // HDR+ adaptive tone curve: lifts dark shadows cleanly, preserves highlights, and boosts mid-tone punch
                if (uHdrPop > 0.01) {
                    float lumaWeights = dot(rgb, vec3(0.2627, 0.6780, 0.0593));
                    if (uIsHdrInput < 0.5) {
                        // Smooth toe-preserving shadow lift: boosts dark detail (0.004..0.55) while keeping 0.0 pure black
                        float shadowBand = smoothstep(0.004, 0.04, lumaWeights) * (1.0 - smoothstep(0.20, 0.58, lumaWeights));
                        float shadowGain = 1.0 + (0.62 * uHdrPop) * shadowBand;
                        rgb = rgb * shadowGain + vec3(0.016 * uHdrPop) * shadowBand;

                        // Highlight compression + crisp mid-tone punch
                        float punch = 1.0 + 0.18 * uHdrPop;
                        vec3 curved = clamp((rgb - 0.45) * punch + 0.45, 0.0, 1.35);
                        rgb = curved / (vec3(1.0) + max(curved - 0.82, vec3(0.0)) * (0.48 * uHdrPop));
                    } else {
                        // Linear 10-bit HDR10/HLG space: gentle shadow lift + micro-contrast preserving >1.0 peak nits
                        float hdrShadowBand = (1.0 - smoothstep(0.02, 0.25, lumaWeights));
                        rgb = rgb * (1.0 + 0.22 * uHdrPop * hdrShadowBand);
                        rgb = max((rgb - 0.18) * (1.0 + 0.14 * uHdrPop) + 0.18, vec3(0.0));
                    }
                    // Selective vibrance: subtly enriches muted colors while protecting saturated skin/sky
                    float maxC = max(rgb.r, max(rgb.g, rgb.b));
                    float minC = min(rgb.r, min(rgb.g, rgb.b));
                    float satAmt = (maxC > 0.001) ? ((maxC - minC) / maxC) : 0.0;
                    float vibFactor = 1.0 + (uHdrPop * 0.14) * (1.0 - clamp(satAmt * 1.4, 0.0, 1.0));
                    float vLuma = dot(rgb, vec3(0.2627, 0.6780, 0.0593));
                    rgb = mix(vec3(vLuma), rgb, vibFactor);
                }

                // Fused brightness + contrast + saturation + RGB white balance
                float pivot = (uIsHdrInput > 0.5) ? 0.18 : 0.5;
                rgb = (rgb - pivot) * uContrastFactor + pivot + uBrightness;
                float luma = dot(rgb, vec3(0.2627, 0.6780, 0.0593));
                rgb = mix(vec3(luma), rgb, uSaturation);
                rgb *= uRgbScale;

                if (uIsHdrInput < 0.5) {
                    rgb = clamp(rgb, vec3(0.0), vec3(1.0));
                } else {
                    rgb = max(rgb, vec3(0.0));
                }
                gl_FragColor = vec4(rgb, center.a);
            }
        """
    }
}
