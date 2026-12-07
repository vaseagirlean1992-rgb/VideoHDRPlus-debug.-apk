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
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.example.media.VideoSizeOptimizer
import com.example.model.DeviceCapabilities
import com.example.model.FileSizeTargetPreset
import com.example.model.HdrExportMode
import com.example.model.UpscaleMode
import com.example.model.VideoCodecPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
import com.example.ui.components.ProSliderControl
import com.example.ui.components.SelectablePill
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.formatFileSize
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurfaceHigh
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoExportConfigPanel(
    state: VideoEditState,
    capabilities: DeviceCapabilities = DeviceCapabilities(),
    onUpdateState: ((VideoEditState) -> VideoEditState) -> Unit,
    onSetUpscaleMode: (UpscaleMode) -> Unit,
    onExport: () -> Unit
) {
    val isHardwareCappedBelow4k = !capabilities.supports4kHevcEncode && capabilities.maxHardwareVideoWidth < 3840
    val estimatedBytes = VideoSizeOptimizer.estimateOutputSizeBytes(state)
    val effectiveVideoBps = VideoSizeOptimizer.computeEffectiveVideoBitrateBps(state)
    val effectiveMbps = effectiveVideoBps / 1_000_000.0
    val qualityScore = VideoSizeOptimizer.computePerceptualQualityScore(state)
    val savingsPct = VideoSizeOptimizer.computeSavingsPercent(state)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.HdrOn, contentDescription = null, tint = HdrAmber)
        val headerTitle = if (isHardwareCappedBelow4k) {
            "Upscale ${capabilities.maxHardwareVideoWidth}×${capabilities.maxHardwareVideoHeight}p (Limită Hardware) & HDR+"
        } else {
            "Upscale 3840×2160p & Export 4K HDR"
        }
        Text(headerTitle, style = MaterialTheme.typography.titleMedium)
    }

    Text("Mod Procesare (Automat / Manual)", style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        UpscaleMode.entries.forEach { mode ->
            SelectablePill(
                label = mode.label,
                selected = state.upscaleMode == mode,
                onClick = { onSetUpscaleMode(mode) },
                accentColor = if (mode == UpscaleMode.AUTO) HdrAmber else DolbyCyan,
                testTag = "export_upscale_mode_${mode.name}",
                modifier = Modifier.weight(1f)
            )
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Compress, contentDescription = null, tint = EmeraldOk)
        Text("Compresie Inteligentă (4+ GB → ≤ 2 GB · Fără Pierdere)", style = MaterialTheme.typography.titleSmall)
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(FileSizeTargetPreset.entries) { preset ->
            SelectablePill(
                label = preset.label,
                selected = state.fileSizeTargetPreset == preset,
                onClick = {
                    onUpdateState {
                        it.copy(
                            fileSizeTargetPreset = preset,
                            codecPreset = if (preset != FileSizeTargetPreset.UNLIMITED && it.codecPreset == VideoCodecPreset.AVC_H264) {
                                VideoCodecPreset.HEVC_H265
                            } else {
                                it.codecPreset
                            },
                            highEfficiencyVbr = true
                        )
                    }
                },
                accentColor = EmeraldOk,
                testTag = "export_size_target_${preset.name}"
            )
        }
    }

    if (state.fileSizeTargetPreset == FileSizeTargetPreset.CUSTOM) {
        val labelValue = if (state.customMaxSizeMb >= 1000) {
            String.format(Locale.US, "%.2f GB", state.customMaxSizeMb / 1000f)
        } else {
            "${state.customMaxSizeMb} MB"
        }
        ProSliderControl(
            label = "Dimensiune Maximă Țintă",
            valueText = labelValue,
            value = state.customMaxSizeMb.toFloat(),
            valueRange = 250f..4000f,
            onValueChange = { v ->
                onUpdateState {
                    it.copy(
                        upscaleMode = UpscaleMode.MANUAL,
                        customMaxSizeMb = v.roundToInt()
                    )
                }
            },
            accentColor = EmeraldOk,
            testTag = "export_custom_size_slider"
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Codare VBR Perceptuală (HEVC/AV1)", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "Păstrează detaliile 4K pe scene complexe și reduce dimensiunea",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = state.highEfficiencyVbr,
            onCheckedChange = { checked ->
                onUpdateState { it.copy(highEfficiencyVbr = checked) }
            },
            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = EmeraldOk),
            modifier = Modifier.testTag("export_vbr_switch")
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Mod Export Rapid (GOP Extins Hardware)", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "Folosește interval GOP de 3s pentru viteză mai mare pe filme lungi, păstrând claritatea GPU HDR+",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = state.fastTurboExport,
            onCheckedChange = { checked ->
                onUpdateState { it.copy(fastTurboExport = checked) }
            },
            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = HdrAmber),
            modifier = Modifier.testTag("export_fast_turbo_switch")
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceHigh,
        border = BorderStroke(1.dp, EmeraldOk.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val sourceTxt = if (state.sourceFileSizeBytes > 0L) formatFileSize(state.sourceFileSizeBytes) else "—"
                val savingsTxt = if (savingsPct > 0) " (-$savingsPct%)" else ""
                Text(
                    text = "Sursă: $sourceTxt → Estimat: ~${formatFileSize(estimatedBytes)}$savingsTxt",
                    style = MaterialTheme.typography.titleSmall,
                    color = EmeraldOk
                )
                TelemetryBadge(label = "Calitate ~$qualityScore%", accentColor = HdrAmber)
            }
            val gopTxt = if (state.fastTurboExport) "3s GOP" else "2s GOP"
            Text(
                text = String.format(
                    Locale.US,
                    "Bitrate calculat: %.1f Mbps · Codec %s · %s",
                    effectiveMbps,
                    state.codecPreset.shortTag,
                    if (state.highEfficiencyVbr) "VBR $gopTxt" else "CBR"
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (effectiveMbps < 4.5 && (state.resolutionPreset == VideoResolutionPreset.UHD_4K || state.resolutionPreset == VideoResolutionPreset.QHD_2K)) {
                Text(
                    text = "Bitrate redus (${String.format(Locale.US, "%.1f", effectiveMbps)} Mbps) pentru ${state.resolutionPreset.label} — selectează \"Fără limită\" pentru claritate maximă.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HdrAmber
                )
            }
        }
    }

    val resSectionTitle = if (isHardwareCappedBelow4k) {
        "Rezoluție Ieșire (Limită telefon: ${capabilities.maxHardwareVideoWidth}×${capabilities.maxHardwareVideoHeight}p)"
    } else {
        "Rezoluție Ieșire"
    }
    Text(resSectionTitle, style = MaterialTheme.typography.titleSmall)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        VideoResolutionPreset.entries.forEach { res ->
            val pillLabel = when {
                isHardwareCappedBelow4k && res == VideoResolutionPreset.QHD_2K ->
                    "2K QHD (2560×1440p · Max HW)"
                isHardwareCappedBelow4k && res == VideoResolutionPreset.UHD_4K ->
                    "4K UHD (Limită HW → 2K)"
                else -> res.label
            }
            SelectablePill(
                label = pillLabel,
                selected = state.resolutionPreset == res,
                onClick = {
                    onUpdateState {
                        it.copy(upscaleMode = UpscaleMode.MANUAL, resolutionPreset = res)
                    }
                },
                accentColor = HdrAmber,
                testTag = "export_res_${res.name}"
            )
        }
    }

    Text("Plafon Bitrate Video (HEVC / 4K)", style = MaterialTheme.typography.titleSmall)
    val bitrateChoices = (listOf(state.targetBitrateMbps, 8, 12, 18, 26)).distinct().sorted()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        bitrateChoices.forEach { mbps ->
            SelectablePill(
                label = "$mbps Mbps",
                selected = state.targetBitrateMbps == mbps,
                onClick = {
                    onUpdateState {
                        it.copy(upscaleMode = UpscaleMode.MANUAL, targetBitrateMbps = mbps)
                    }
                },
                accentColor = DolbyCyan,
                testTag = "export_bitrate_$mbps"
            )
        }
    }

    Text("Codec Video", style = MaterialTheme.typography.titleSmall)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        VideoCodecPreset.entries.forEach { codec ->
            SelectablePill(
                label = codec.label,
                selected = state.codecPreset == codec,
                onClick = {
                    onUpdateState {
                        it.copy(upscaleMode = UpscaleMode.MANUAL, codecPreset = codec)
                    }
                },
                accentColor = DolbyCyan,
                testTag = "export_codec_${codec.name}"
            )
        }
    }

    Text("Pipeline HDR / Tone-Mapping", style = MaterialTheme.typography.titleSmall)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HdrExportMode.entries.forEach { mode ->
            val selected = state.hdrExportMode == mode
            Surface(
                onClick = {
                    onUpdateState {
                        it.copy(upscaleMode = UpscaleMode.MANUAL, hdrExportMode = mode)
                    }
                },
                shape = RoundedCornerShape(14.dp),
                color = if (selected) HdrAmber.copy(alpha = 0.14f) else StudioSurfaceHigh,
                border = BorderStroke(1.dp, if (selected) HdrAmber else StudioBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("export_hdr_mode_${mode.name}")
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (selected) HdrAmber else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = mode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(4.dp))
    val buttonLabel = if (state.fileSizeTargetPreset != FileSizeTargetPreset.UNLIMITED) {
        "Exportă ${state.resolutionPreset.label} (${state.fileSizeTargetPreset.shortBadge})"
    } else {
        "Transformă în ${state.resolutionPreset.label}"
    }
    Button(
        onClick = onExport,
        colors = ButtonDefaults.buttonColors(containerColor = HdrAmber, contentColor = ObsidianBg),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("video_main_export_button")
    ) {
        Icon(Icons.Rounded.FileDownload, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(
            text = buttonLabel,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
    }
}
