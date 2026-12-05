package com.example.media

import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import com.example.model.VideoAspectPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
import kotlin.math.abs

@UnstableApi
object VideoEffectsFactory {

    /**
     * Builds GPU OpenGL effects shared by ExoPlayer real-time preview and Transformer export.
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

        // Apply custom GLSL 4K detail reconstruction & deblock/denoise shader
        if (state.detailSharpness > 0.01f || state.denoiseDeblock > 0.01f) {
            effects.add(
                UpscaleEnhanceGlEffect(
                    sharpness = state.detailSharpness,
                    denoiseDeblock = state.denoiseDeblock
                )
            )
        }

        val combinedBrightness = (state.brightness +
            state.lutPreset.brightnessOffset * 0.6f +
            (state.hdrPopGain - 0.08f).coerceAtLeast(0f) * 0.03f)
            .coerceIn(-0.65f, 0.65f)
        if (abs(combinedBrightness) > 0.005f) {
            effects.add(Brightness(combinedBrightness))
        }

        // Media3 Contrast(c) applies (1+c)/(1-c), so keep c conservative to prevent highlight clipping
        val combinedContrast = (state.contrast * 0.55f +
            state.lutPreset.contrastOffset * 0.55f +
            (state.hdrPopGain - 0.08f).coerceAtLeast(0f) * 0.06f)
            .coerceIn(-0.65f, 0.65f)
        if (abs(combinedContrast) > 0.005f) {
            effects.add(Contrast(combinedContrast))
        }

        val combinedSat = (state.saturation +
            state.lutPreset.saturationOffset * 0.70f +
            (state.hdrPopGain - 0.08f).coerceAtLeast(0f) * 4f)
            .coerceIn(-100f, 100f)
        if (abs(combinedSat) > 0.5f || abs(state.hue) > 0.5f) {
            effects.add(
                HslAdjustment.Builder()
                    .adjustHue(state.hue)
                    .adjustSaturation(combinedSat)
                    .build()
            )
        }

        val rScale = state.lutPreset.redScale.coerceIn(0.4f, 1.8f)
        val gScale = state.lutPreset.greenScale.coerceIn(0.4f, 1.8f)
        val bScale = state.lutPreset.blueScale.coerceIn(0.4f, 1.8f)
        if (abs(rScale - 1f) > 0.005f || abs(gScale - 1f) > 0.005f || abs(bScale - 1f) > 0.005f) {
            effects.add(
                RgbAdjustment.Builder()
                    .setRedScale(rScale)
                    .setGreenScale(gScale)
                    .setBlueScale(bScale)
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
        processor.clarityDb = state.clarityDb
        processor.masterGainDb = state.masterGainDb
    }
}
