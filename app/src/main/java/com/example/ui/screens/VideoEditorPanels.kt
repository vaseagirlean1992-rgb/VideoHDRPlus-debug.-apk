package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AudioSpatialPreset
import com.example.model.ColorLutPreset
import com.example.model.UpscaleMode
import com.example.model.VideoAspectPreset
import com.example.model.VideoEditState
import com.example.ui.components.ProSliderControl
import com.example.ui.components.SelectablePill
import com.example.ui.components.SpatialSpectrumVisualizer
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.formatDurationMs
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurfaceHigh
import com.example.ui.theme.StudioSurfaceHighest
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun VideoColorGradingPanel(
    state: VideoEditState,
    onUpdateState: ((VideoEditState) -> VideoEditState) -> Unit,
    onApplyLut: (ColorLutPreset) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Palette, contentDescription = null, tint = HdrAmber)
        Text("Preseturi LUT Cinema HDR10+", style = MaterialTheme.typography.titleMedium)
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ColorLutPreset.entries) { preset ->
            SelectablePill(
                label = preset.label,
                selected = state.lutPreset == preset,
                onClick = { onApplyLut(preset) },
                accentColor = HdrAmber,
                testTag = "video_lut_${preset.name}"
            )
        }
    }

    ProSliderControl(
        label = "Claritate GPU 4K (Upscale Detalii)",
        valueText = "${(state.detailSharpness * 100).roundToInt()}%",
        value = state.detailSharpness,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, detailSharpness = v) } },
        accentColor = DolbyCyan,
        testTag = "video_slider_detail_sharpness"
    )
    ProSliderControl(
        label = "Deblock & Denoise (Video 480p/SD)",
        valueText = "${(state.denoiseDeblock * 100).roundToInt()}%",
        value = state.denoiseDeblock,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, denoiseDeblock = v) } },
        accentColor = DolbyCyan,
        testTag = "video_slider_denoise_deblock"
    )
    ProSliderControl(
        label = "HDR10+ Dynamic Pop",
        valueText = "${(state.hdrPopGain * 100).roundToInt()}%",
        value = state.hdrPopGain,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, hdrPopGain = v) } },
        accentColor = HdrAmber,
        testTag = "video_slider_hdr_pop"
    )
    ProSliderControl(
        label = "Luminozitate",
        valueText = "${(state.brightness * 100).roundToInt()}%",
        value = state.brightness,
        valueRange = -0.45f..0.45f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, brightness = v) } },
        testTag = "video_slider_brightness"
    )
    ProSliderControl(
        label = "Contrast",
        valueText = "${(state.contrast * 100).roundToInt()}%",
        value = state.contrast,
        valueRange = -0.45f..0.45f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, contrast = v) } },
        testTag = "video_slider_contrast"
    )
    ProSliderControl(
        label = "Saturație Culoare",
        valueText = "${state.saturation.roundToInt()}",
        value = state.saturation,
        valueRange = -100f..100f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, saturation = v) } },
        accentColor = DolbyCyan,
        testTag = "video_slider_saturation"
    )
    ProSliderControl(
        label = "Nuanță (Hue)",
        valueText = "${state.hue.roundToInt()}°",
        value = state.hue,
        valueRange = -45f..45f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, hue = v) } },
        accentColor = DolbyCyan,
        testTag = "video_slider_hue"
    )
}

@Composable
fun VideoTrimAndGeometryPanel(
    state: VideoEditState,
    totalDurationMs: Long,
    onUpdateState: ((VideoEditState) -> VideoEditState) -> Unit
) {
    val safeMax = totalDurationMs.coerceAtLeast(1000L).toFloat()
    val startVal = state.trimStartMs.toFloat().coerceIn(0f, safeMax - 200f)
    val endVal = (if (state.trimEndMs > state.trimStartMs) state.trimEndMs else totalDurationMs)
        .toFloat().coerceIn(startVal + 200f, safeMax)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.ContentCut, contentDescription = null, tint = HdrAmber)
        Text("Decupare Temporală (Trim)", style = MaterialTheme.typography.titleMedium)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "Start: ${formatDurationMs(startVal.toLong())}",
            style = MaterialTheme.typography.labelMedium,
            color = HdrAmber
        )
        Text(
            text = "Final: ${formatDurationMs(endVal.toLong())}",
            style = MaterialTheme.typography.labelMedium,
            color = DolbyCyan
        )
    }

    RangeSlider(
        value = startVal..endVal,
        onValueChange = { range ->
            onUpdateState {
                it.copy(
                    trimStartMs = range.start.toLong(),
                    trimEndMs = range.endInclusive.toLong()
                )
            }
        },
        valueRange = 0f..safeMax,
        colors = SliderDefaults.colors(
            thumbColor = HdrAmber,
            activeTrackColor = HdrAmber,
            inactiveTrackColor = StudioSurfaceHighest
        ),
        modifier = Modifier.testTag("video_trim_range_slider")
    )

    Text("Viteză Redare & Export", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(listOf(0.5f, 1.0f, 1.5f, 2.0f)) { spd ->
            SelectablePill(
                label = "${spd}x",
                selected = abs(state.playbackSpeed - spd) < 0.01f,
                onClick = { onUpdateState { it.copy(playbackSpeed = spd) } },
                accentColor = DolbyCyan,
                testTag = "video_speed_$spd"
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Rotație: ${state.rotationDegrees.toInt()}°", style = MaterialTheme.typography.titleSmall)
        OutlinedButton(
            onClick = {
                onUpdateState { it.copy(rotationDegrees = (it.rotationDegrees + 90f) % 360f) }
            },
            modifier = Modifier.testTag("video_rotate_button")
        ) {
            Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Rotește 90°")
        }
    }

    Text("Format Cadru (Aspect Ratio)", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(VideoAspectPreset.entries) { ratio ->
            SelectablePill(
                label = ratio.label,
                selected = state.aspectPreset == ratio,
                onClick = { onUpdateState { it.copy(aspectPreset = ratio) } },
                accentColor = HdrAmber,
                testTag = "video_aspect_${ratio.name}"
            )
        }
    }
}

@Composable
fun DolbyAtmosAudioPanel(
    state: VideoEditState,
    onUpdateState: ((VideoEditState) -> VideoEditState) -> Unit,
    onApplyPreset: (AudioSpatialPreset) -> Unit,
    onPickAudioTrack: () -> Unit,
    onClearAudioTrack: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = DolbyCyan)
            Text("Motor Spațial Dolby Atmos DSP", style = MaterialTheme.typography.titleMedium)
        }
        TelemetryBadge(label = state.audioPreset.badge, accentColor = DolbyCyan)
    }

    SpatialSpectrumVisualizer(
        spatialWidth = state.spatialWidth,
        bassBoostDb = state.bassBoostDb,
        clarityDb = state.clarityDb,
        enabled = !state.muteOriginalAudio
    )

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(AudioSpatialPreset.entries) { preset ->
            SelectablePill(
                label = preset.label,
                selected = state.audioPreset == preset,
                onClick = { onApplyPreset(preset) },
                accentColor = DolbyCyan,
                testTag = "audio_preset_${preset.name}"
            )
        }
    }

    ProSliderControl(
        label = "Lățime Spațială 3D Surround",
        valueText = "${(state.spatialWidth * 100).roundToInt()}%",
        value = state.spatialWidth,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(spatialWidth = v) } },
        accentColor = DolbyCyan,
        testTag = "audio_slider_spatial_width"
    )
    ProSliderControl(
        label = "Sub-Bass Boost",
        valueText = "+${((state.bassBoostDb * 10f).roundToInt() / 10f)} dB",
        value = state.bassBoostDb,
        valueRange = -4f..9f,
        onValueChange = { v -> onUpdateState { it.copy(bassBoostDb = v) } },
        accentColor = DolbyCyan,
        testTag = "audio_slider_bass"
    )
    ProSliderControl(
        label = "Claritate Dialog & Înalte",
        valueText = "+${((state.clarityDb * 10f).roundToInt() / 10f)} dB",
        value = state.clarityDb,
        valueRange = -4f..9f,
        onValueChange = { v -> onUpdateState { it.copy(clarityDb = v) } },
        accentColor = HdrAmber,
        testTag = "audio_slider_clarity"
    )
    ProSliderControl(
        label = "Master Gain (Limiter Activ)",
        valueText = "${((state.masterGainDb * 10f).roundToInt() / 10f)} dB",
        value = state.masterGainDb,
        valueRange = -9f..9f,
        onValueChange = { v -> onUpdateState { it.copy(masterGainDb = v) } },
        accentColor = HdrAmber,
        testTag = "audio_slider_master_gain"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Dezactivează audio original", style = MaterialTheme.typography.titleSmall)
        Switch(
            checked = state.muteOriginalAudio,
            onCheckedChange = { checked -> onUpdateState { it.copy(muteOriginalAudio = checked) } },
            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = DolbyCyan),
            modifier = Modifier.testTag("audio_mute_original_switch")
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceHigh,
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.AudioFile, contentDescription = null, tint = DolbyCyan)
                Column {
                    Text("Pistă Audio Secundară (Mixaj)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = state.audioOverlayName ?: "Nicio muzică/pistă externă adăugată",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (state.audioOverlayUri != null) {
                IconButton(
                    onClick = onClearAudioTrack,
                    modifier = Modifier.testTag("clear_overlay_audio_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Elimină pistă audio")
                }
            } else {
                TextButton(
                    onClick = onPickAudioTrack,
                    modifier = Modifier.testTag("add_overlay_audio_button")
                ) {
                    Text("Adaugă")
                }
            }
        }
    }
}
