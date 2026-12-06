package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.NoiseControlOff
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AudioBitratePreset
import com.example.model.AudioEditState
import com.example.model.AudioExportFormat
import com.example.model.AudioSampleRatePreset
import com.example.model.AudioSpatialPreset
import com.example.model.UpscaleMode
import com.example.ui.components.ProSliderControl
import com.example.ui.components.SelectablePill
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.formatDurationMs
import com.example.ui.components.formatFileSize
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioSurfaceHigh
import com.example.ui.theme.StudioSurfaceHighest
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AudioAtmosSpatialPanel(
    state: AudioEditState,
    onUpdateState: ((AudioEditState) -> AudioEditState) -> Unit,
    onApplyPreset: (AudioSpatialPreset) -> Unit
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
            Icon(Icons.Rounded.SurroundSound, contentDescription = null, tint = DolbyCyan)
            Text("Preseturi Dolby Atmos 3D", style = MaterialTheme.typography.titleMedium)
        }
        TelemetryBadge(label = state.audioPreset.badge, accentColor = DolbyCyan)
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(AudioSpatialPreset.entries) { preset ->
            SelectablePill(
                label = preset.label,
                selected = state.audioPreset == preset,
                onClick = { onApplyPreset(preset) },
                accentColor = DolbyCyan,
                testTag = "audio_studio_preset_${preset.name}"
            )
        }
    }

    ProSliderControl(
        label = "Lățime Spațială Dolby Atmos 3D",
        valueText = "${(state.spatialWidth * 100).roundToInt()}%",
        value = state.spatialWidth,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, spatialWidth = v) } },
        accentColor = DolbyCyan,
        testTag = "audio_studio_spatial_width"
    )
    ProSliderControl(
        label = "Ambianță & Reverb Sală 3D",
        valueText = "${(state.reverbMix * 100).roundToInt()}%",
        value = state.reverbMix,
        valueRange = 0f..0.60f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, reverbMix = v) } },
        accentColor = DolbyCyan,
        testTag = "audio_studio_reverb"
    )
    ProSliderControl(
        label = "Focalizare Voce & Dialog Center",
        valueText = "${(state.vocalFocusStrength * 100).roundToInt()}%",
        value = state.vocalFocusStrength,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, vocalFocusStrength = v) } },
        accentColor = HdrAmber,
        testTag = "audio_studio_vocal_focus"
    )
    ProSliderControl(
        label = "Balans Stereo (Stânga / Dreapta)",
        valueText = if (abs(state.balance) < 0.04f) "Centru" else "${(state.balance * 100).roundToInt()}%",
        value = state.balance,
        valueRange = -1f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, balance = v) } },
        accentColor = EmeraldOk,
        testTag = "audio_studio_balance"
    )
}

@Composable
fun AudioNoiseAndRestorePanel(
    state: AudioEditState,
    onUpdateState: ((AudioEditState) -> AudioEditState) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.NoiseControlOff, contentDescription = null, tint = EmeraldOk)
        Text("Eliminare Zgomot & Restaurare 123 → 320+ kbps", style = MaterialTheme.typography.titleMedium)
    }

    ProSliderControl(
        label = "Eliminare Zgomot din Jur (Noise Gate / Hiss)",
        valueText = "${(state.noiseReductionStrength * 100).roundToInt()}%",
        value = state.noiseReductionStrength,
        valueRange = 0f..1f,
        onValueChange = { v ->
            onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, noiseReductionStrength = v) }
        },
        accentColor = EmeraldOk,
        testTag = "audio_studio_noise_reduction"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Filtru De-Hum 50/60 Hz & Vânt (< 72 Hz)", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "Taie bâzâitul de rețea, zgomotul de vânt și huruitul ambiental",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = state.deHumEnabled,
            onCheckedChange = { checked ->
                onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, deHumEnabled = checked) }
            },
            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = EmeraldOk),
            modifier = Modifier.testTag("audio_studio_dehum_switch")
        )
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = HdrAmber)
        Text("Reconstrucție Armonici Hi-Res", style = MaterialTheme.typography.titleSmall)
    }

    ProSliderControl(
        label = "Restaurare Înaltă (MP3 123 kbps → HD 320+ kbps)",
        valueText = "${(state.hiResRestoreStrength * 100).roundToInt()}%",
        value = state.hiResRestoreStrength,
        valueRange = 0f..1f,
        onValueChange = { v ->
            onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, hiResRestoreStrength = v) }
        },
        accentColor = HdrAmber,
        testTag = "audio_studio_hires_restore"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Normalizare Volum Studio (-14 LUFS)", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "Echilibrează piesele încete fără distorsiuni cu limiter activ",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = state.loudnessNormalize,
            onCheckedChange = { checked ->
                onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, loudnessNormalize = checked) }
            },
            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = DolbyCyan),
            modifier = Modifier.testTag("audio_studio_normalize_switch")
        )
    }
}

@Composable
fun AudioEqAndTrimPanel(
    state: AudioEditState,
    totalDurationMs: Long,
    onUpdateState: ((AudioEditState) -> AudioEditState) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Equalizer, contentDescription = null, tint = DolbyCyan)
        Text("Egalizator Pro 4 Benzi & Mastering", style = MaterialTheme.typography.titleMedium)
    }

    ProSliderControl(
        label = "Sub-Bass Boost (115 Hz)",
        valueText = "${((state.bassBoostDb * 10f).roundToInt() / 10f)} dB",
        value = state.bassBoostDb,
        valueRange = -6f..9f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, bassBoostDb = v) } },
        accentColor = DolbyCyan,
        testTag = "audio_studio_bass"
    )
    ProSliderControl(
        label = "Căldură & Medii Joase (360 Hz)",
        valueText = "${((state.warmthDb * 10f).roundToInt() / 10f)} dB",
        value = state.warmthDb,
        valueRange = -6f..9f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, warmthDb = v) } },
        accentColor = DolbyCyan,
        testTag = "audio_studio_warmth"
    )
    ProSliderControl(
        label = "Claritate Voce & Instrumente (3.4 kHz)",
        valueText = "${((state.clarityDb * 10f).roundToInt() / 10f)} dB",
        value = state.clarityDb,
        valueRange = -6f..9f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, clarityDb = v) } },
        accentColor = HdrAmber,
        testTag = "audio_studio_clarity"
    )
    ProSliderControl(
        label = "Aer & Strălucire Înalte (8.5 kHz)",
        valueText = "${((state.airDb * 10f).roundToInt() / 10f)} dB",
        value = state.airDb,
        valueRange = -6f..9f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, airDb = v) } },
        accentColor = HdrAmber,
        testTag = "audio_studio_air"
    )
    ProSliderControl(
        label = "Master Gain (Peak Limiter)",
        valueText = "${((state.masterGainDb * 10f).roundToInt() / 10f)} dB",
        value = state.masterGainDb,
        valueRange = -9f..9f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, masterGainDb = v) } },
        accentColor = EmeraldOk,
        testTag = "audio_studio_master_gain"
    )

    val safeMax = totalDurationMs.coerceAtLeast(1000L).toFloat()
    val startVal = state.trimStartMs.toFloat().coerceIn(0f, safeMax - 200f)
    val endVal = (if (state.trimEndMs > state.trimStartMs) state.trimEndMs else totalDurationMs)
        .toFloat().coerceIn(startVal + 200f, safeMax)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.ContentCut, contentDescription = null, tint = HdrAmber)
        Text("Tăiere (Trim) & Viteză / Fade", style = MaterialTheme.typography.titleSmall)
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Start: ${formatDurationMs(startVal.toLong())}", style = MaterialTheme.typography.labelMedium, color = HdrAmber)
        Text("Final: ${formatDurationMs(endVal.toLong())}", style = MaterialTheme.typography.labelMedium, color = DolbyCyan)
    }
    RangeSlider(
        value = startVal..endVal,
        onValueChange = { r ->
            onUpdateState { it.copy(trimStartMs = r.start.toLong(), trimEndMs = r.endInclusive.toLong()) }
        },
        valueRange = 0f..safeMax,
        colors = SliderDefaults.colors(
            thumbColor = HdrAmber,
            activeTrackColor = HdrAmber,
            inactiveTrackColor = StudioSurfaceHighest
        ),
        modifier = Modifier.testTag("audio_studio_trim_slider")
    )

    Text("Viteză Redare & Export", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(listOf(0.75f, 1.0f, 1.25f, 1.5f)) { spd ->
            SelectablePill(
                label = "${spd}x",
                selected = abs(state.playbackSpeed - spd) < 0.01f,
                onClick = { onUpdateState { it.copy(playbackSpeed = spd) } },
                accentColor = DolbyCyan,
                testTag = "audio_studio_speed_$spd"
            )
        }
    }

    Text("Fade-In / Fade-Out", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(listOf(0, 1000, 2000, 3000)) { ms ->
            SelectablePill(
                label = if (ms == 0) "Fără Fade" else "${ms / 1000}s Fade",
                selected = state.fadeInMs == ms && state.fadeOutMs == ms,
                onClick = { onUpdateState { it.copy(fadeInMs = ms, fadeOutMs = ms) } },
                accentColor = EmeraldOk,
                testTag = "audio_studio_fade_$ms"
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioExportConfigPanel(
    state: AudioEditState,
    onUpdateState: ((AudioEditState) -> AudioEditState) -> Unit,
    onExport: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = DolbyCyan)
        Text("Format Audio & Upscale Bitrate (320+ kbps)", style = MaterialTheme.typography.titleMedium)
    }

    Text("Format Export Audio", style = MaterialTheme.typography.titleSmall)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        AudioExportFormat.entries.forEach { fmt ->
            SelectablePill(
                label = fmt.label,
                selected = state.exportFormat == fmt,
                onClick = {
                    onUpdateState {
                        val nextBitrate = when (fmt) {
                            AudioExportFormat.WAV_LOSSLESS -> AudioBitratePreset.LOSSLESS
                            AudioExportFormat.MP3_ATMOS -> AudioBitratePreset.KBPS_320
                            else -> if (it.bitratePreset == AudioBitratePreset.LOSSLESS) {
                                AudioBitratePreset.KBPS_512
                            } else {
                                it.bitratePreset
                            }
                        }
                        it.copy(
                            upscaleMode = UpscaleMode.MANUAL,
                            exportFormat = fmt,
                            bitratePreset = nextBitrate
                        )
                    }
                },
                accentColor = DolbyCyan,
                testTag = "audio_export_format_${fmt.name}"
            )
        }
    }

    Text("Bitrate Țintă (123 kbps → 320 kbps / Lossless)", style = MaterialTheme.typography.titleSmall)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        AudioBitratePreset.entries.forEach { preset ->
            SelectablePill(
                label = preset.label,
                selected = state.bitratePreset == preset,
                onClick = {
                    onUpdateState {
                        val nextFmt = when {
                            preset == AudioBitratePreset.LOSSLESS -> AudioExportFormat.WAV_LOSSLESS
                            it.exportFormat == AudioExportFormat.WAV_LOSSLESS -> AudioExportFormat.M4A_AAC
                            it.exportFormat == AudioExportFormat.MP3_ATMOS && preset.bps > 320_000 -> AudioExportFormat.M4A_AAC
                            else -> it.exportFormat
                        }
                        it.copy(
                            upscaleMode = UpscaleMode.MANUAL,
                            bitratePreset = preset,
                            exportFormat = nextFmt
                        )
                    }
                },
                accentColor = HdrAmber,
                testTag = "audio_export_bitrate_${preset.name}"
            )
        }
    }

    Text("Frecvență Eșantionare (Sample Rate)", style = MaterialTheme.typography.titleSmall)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        AudioSampleRatePreset.entries.forEach { sr ->
            SelectablePill(
                label = sr.label,
                selected = state.sampleRatePreset == sr,
                onClick = {
                    onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, sampleRatePreset = sr) }
                },
                accentColor = EmeraldOk,
                testTag = "audio_export_sr_${sr.hz}"
            )
        }
    }

    val durSec = ((if (state.trimEndMs > state.trimStartMs) state.trimEndMs - state.trimStartMs else state.durationMs)
        .coerceAtLeast(1000L) / 1000.0) / state.playbackSpeed.coerceAtLeast(0.5f)
    val effectiveSampleRate = when (state.exportFormat) {
        AudioExportFormat.WAV_LOSSLESS -> state.sampleRatePreset.hz
        AudioExportFormat.OGG_OPUS -> 48_000
        AudioExportFormat.MP3_ATMOS,
        AudioExportFormat.M4A_AAC -> state.sampleRatePreset.hz.coerceAtMost(48_000)
    }
    val effectiveBps = when (state.exportFormat) {
        AudioExportFormat.WAV_LOSSLESS -> effectiveSampleRate * 2 * 16
        AudioExportFormat.MP3_ATMOS -> 320_000
        AudioExportFormat.M4A_AAC,
        AudioExportFormat.OGG_OPUS -> if (state.bitratePreset == AudioBitratePreset.LOSSLESS) 512_000 else state.bitratePreset.bps
    }
    val estBytes = ((effectiveBps.toDouble() * durSec) / 8.0 * 1.02).toLong().coerceAtLeast(1024L)
    val srcKbpsTxt = if (state.sourceBitrateKbps > 0) "${state.sourceBitrateKbps} kbps" else "Sursă"

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceHigh,
        border = BorderStroke(1.dp, DolbyCyan.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$srcKbpsTxt → ${effectiveBps / 1000} kbps · ${effectiveSampleRate / 1000} kHz",
                    style = MaterialTheme.typography.titleSmall,
                    color = DolbyCyan
                )
                TelemetryBadge(label = state.exportFormat.shortBadge, accentColor = HdrAmber)
            }
            Text(
                text = "Estimat fișier: ~${formatFileSize(estBytes)} · Curățare Zgomot ${(state.noiseReductionStrength * 100).toInt()}% · Atmos 3D",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Spacer(Modifier.height(4.dp))
    Button(
        onClick = onExport,
        colors = ButtonDefaults.buttonColors(containerColor = DolbyCyan, contentColor = ObsidianBg),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("audio_main_export_button")
    ) {
        Icon(Icons.Rounded.FileDownload, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Exportă ${state.exportFormat.shortBadge} (${effectiveBps / 1000} kbps)",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
    }
}
