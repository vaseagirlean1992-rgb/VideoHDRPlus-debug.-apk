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

        val combinedBrightness = (state.brightness + state.lutPreset.brightnessOffset + state.hdrPopGain * 0.08f)
            .coerceIn(-0.85f, 0.85f)
        if (abs(combinedBrightness) > 0.005f) {
            effects.add(Brightness(combinedBrightness))
        }

        val combinedContrast = (state.contrast + state.lutPreset.contrastOffset + state.hdrPopGain * 0.18f)
            .coerceIn(-0.85f, 0.85f)
        if (abs(combinedContrast) > 0.005f) {
            effects.add(Contrast(combinedContrast))
        }

        val combinedSat = (state.saturation + state.lutPreset.saturationOffset + state.hdrPopGain * 14f)
            .coerceIn(-100f, 100f)
        if (abs(combinedSat) > 0.5f || abs(state.hue) > 0.5f) {
            effects.add(
                HslAdjustment.Builder()
                    .adjustHue(state.hue)
                    .adjustSaturation(combinedSat)
                    .build()
            )
        }

        val rScale = (state.lutPreset.redScale + state.hdrPopGain * 0.04f).coerceIn(0.4f, 1.8f)
        val gScale = (state.lutPreset.greenScale + state.hdrPopGain * 0.02f).coerceIn(0.4f, 1.8f)
        val bScale = (state.lutPreset.blueScale + state.hdrPopGain * 0.04f).coerceIn(0.4f, 1.8f)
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
