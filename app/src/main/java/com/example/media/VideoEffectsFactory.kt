package com.example.media

import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import com.example.model.VideoAspectPreset
import com.example.model.VideoEditState
import kotlin.math.abs

@UnstableApi
object VideoEffectsFactory {

    /**
     * Builds GPU OpenGL effects shared by ExoPlayer real-time preview and Transformer export.
     * Collapses detail sharpening, deblocking, brightness, contrast, saturation, and RGB balance
     * into a single fused GLSL shader pass so 4K rendering stays fast on mobile GPUs.
     */
    fun buildVideoEffects(
        state: VideoEditState,
        includeOutputResolution: Boolean
    ): List<Effect> {
        val effects = mutableListOf<Effect>()

        if (abs(state.playbackSpeed - 1f) > 0.01f && includeOutputResolution) {
            effects.add(SpeedChangeEffect(state.playbackSpeed))
        }

        if (abs(state.rotationDegrees) > 0.5f) {
            effects.add(
                ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(state.rotationDegrees)
                    .build()
            )
        }

        state.aspectPreset.ratio?.let { ratio ->
            effects.add(
                Presentation.createForAspectRatio(
                    ratio,
                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                )
            )
        }

        if (includeOutputResolution) {
            val targetW = state.resolutionPreset.targetWidth
            val targetH = state.resolutionPreset.targetHeight
            if (targetW != null && targetH != null) {
                val isPortraitSource = state.aspectPreset == VideoAspectPreset.VERTICAL_9_16 ||
                    (state.aspectPreset == VideoAspectPreset.ORIGINAL &&
                        state.sourceHeight > state.sourceWidth &&
                        state.sourceWidth > 0)

                if (state.aspectPreset == VideoAspectPreset.SQUARE_1_1) {
                    effects.add(Presentation.createForHeight(targetH))
                } else if (isPortraitSource) {
                    effects.add(
                        Presentation.createForWidthAndHeight(
                            targetH,
                            targetW,
                            Presentation.LAYOUT_SCALE_TO_FIT
                        )
                    )
                } else {
                    val layoutMode = if (state.aspectPreset == VideoAspectPreset.CINEMA_16_9) {
                        Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                    } else {
                        Presentation.LAYOUT_SCALE_TO_FIT
                    }
                    effects.add(
                        Presentation.createForWidthAndHeight(
                            targetW,
                            targetH,
                            layoutMode
                        )
                    )
                }
            }
        }

        val upscaleRatio = if (includeOutputResolution && state.sourceWidth > 0 && state.resolutionPreset.targetWidth != null) {
            val dstMajor = maxOf(state.resolutionPreset.targetWidth!!, state.resolutionPreset.targetHeight ?: 0)
            val srcMajor = maxOf(state.sourceWidth, state.sourceHeight).coerceAtLeast(1)
            (dstMajor.toFloat() / srcMajor.toFloat()).coerceIn(1f, 4.5f)
        } else {
            1f
        }
        val sampleRadius = when {
            upscaleRatio >= 2.6f -> 2.1f
            upscaleRatio >= 1.7f -> 1.45f
            else -> 1f
        }

        val combinedBrightness = (state.brightness +
            state.lutPreset.brightnessOffset * 0.6f)
            .coerceIn(-0.65f, 0.65f)

        val combinedContrast = (state.contrast * 0.65f +
            state.lutPreset.contrastOffset * 0.70f)
            .coerceIn(-0.65f, 0.65f)

        val combinedSat = (state.saturation +
            state.lutPreset.saturationOffset * 0.75f)
            .coerceIn(-100f, 100f)

        val rScale = state.lutPreset.redScale.coerceIn(0.4f, 1.8f)
        val gScale = state.lutPreset.greenScale.coerceIn(0.4f, 1.8f)
        val bScale = state.lutPreset.blueScale.coerceIn(0.4f, 1.8f)

        val fusedEffect = UpscaleEnhanceGlEffect(
            sharpness = state.detailSharpness,
            denoiseDeblock = state.denoiseDeblock,
            hdrPopGain = state.hdrPopGain,
            brightness = combinedBrightness,
            contrast = combinedContrast,
            saturationOffset = combinedSat,
            redScale = rScale,
            greenScale = gScale,
            blueScale = bScale,
            detailSampleRadius = sampleRadius
        )
        if (!fusedEffect.isNoOp(1, 1)) {
            effects.add(fusedEffect)
        }

        if (abs(state.hue) > 1f) {
            effects.add(
                HslAdjustment.Builder()
                    .adjustHue(state.hue)
                    .build()
            )
        }

        return effects
    }

    fun configureAudioProcessor(
        processor: SpatialMasteringAudioProcessor,
        state: VideoEditState
    ) {
        processor.enabled = !state.muteOriginalAudio
        processor.spatialWidth = state.spatialWidth
        processor.bassBoostDb = state.bassBoostDb
        processor.warmthDb = 0f
        processor.clarityDb = state.clarityDb
        processor.airDb = 0f
        processor.masterGainDb = state.masterGainDb
        processor.noiseReductionStrength = 0f
        processor.deHumEnabled = false
        processor.hiResRestoreStrength = 0f
        processor.reverbMix = 0f
        processor.vocalFocusStrength = 0f
        processor.balance = 0f
        processor.loudnessNormalize = false
    }

    fun configureAudioProcessor(
        processor: SpatialMasteringAudioProcessor,
        state: com.example.model.AudioEditState
    ) {
        processor.enabled = true
        processor.spatialWidth = state.spatialWidth
        processor.bassBoostDb = state.bassBoostDb
        processor.warmthDb = state.warmthDb
        processor.clarityDb = state.clarityDb
        processor.airDb = state.airDb
        processor.masterGainDb = state.masterGainDb
        processor.noiseReductionStrength = state.noiseReductionStrength
        processor.deHumEnabled = state.deHumEnabled
        processor.hiResRestoreStrength = state.hiResRestoreStrength
        processor.reverbMix = state.reverbMix
        processor.vocalFocusStrength = state.vocalFocusStrength
        processor.balance = state.balance
        processor.loudnessNormalize = state.loudnessNormalize
    }
}
