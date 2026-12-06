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

        // In Turbo Export mode, skip 5-tap GPU neighborhood filtering to maximize hardware encoder throughput
        val skipHeavyDetail = includeOutputResolution && state.fastTurboExport
        val effectiveSharpness = if (skipHeavyDetail) 0f else state.detailSharpness
        val effectiveDenoise = if (skipHeavyDetail) 0f else state.denoiseDeblock

        val combinedBrightness = (state.brightness +
            state.lutPreset.brightnessOffset * 0.6f +
            (state.hdrPopGain - 0.08f).coerceAtLeast(0f) * 0.03f)
            .coerceIn(-0.65f, 0.65f)

        val combinedContrast = (state.contrast * 0.55f +
            state.lutPreset.contrastOffset * 0.55f +
            (state.hdrPopGain - 0.08f).coerceAtLeast(0f) * 0.06f)
            .coerceIn(-0.65f, 0.65f)

        val combinedSat = (state.saturation +
            state.lutPreset.saturationOffset * 0.70f +
            (state.hdrPopGain - 0.08f).coerceAtLeast(0f) * 4f)
            .coerceIn(-100f, 100f)

        val rScale = state.lutPreset.redScale.coerceIn(0.4f, 1.8f)
        val gScale = state.lutPreset.greenScale.coerceIn(0.4f, 1.8f)
        val bScale = state.lutPreset.blueScale.coerceIn(0.4f, 1.8f)

        val fusedEffect = UpscaleEnhanceGlEffect(
            sharpness = effectiveSharpness,
            denoiseDeblock = effectiveDenoise,
            brightness = combinedBrightness,
            contrast = combinedContrast,
            saturationOffset = combinedSat,
            redScale = rScale,
            greenScale = gScale,
            blueScale = bScale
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
