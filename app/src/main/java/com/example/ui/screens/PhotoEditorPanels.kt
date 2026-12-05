package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ColorLutPreset
import com.example.model.ColorizeStyle
import com.example.model.PhotoEditState
import com.example.model.PhotoExportFormat
import com.example.model.PhotoResolutionPreset
import com.example.model.UpscaleMode
import com.example.model.VideoAspectPreset
import com.example.ui.components.ProSliderControl
import com.example.ui.components.SelectablePill
import com.example.ui.components.TelemetryBadge
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurfaceHigh
import kotlin.math.roundToInt

@Composable
fun PhotoFaceAndRestorePanel(
    state: PhotoEditState,
    onUpdateState: ((PhotoEditState) -> PhotoEditState) -> Unit,
    onUndoSpot: () -> Unit,
    onClearSpots: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.FaceRetouchingNatural, contentDescription = null, tint = EmeraldOk)
        Text("Curățare Ten (Fără Puncte Negre)", style = MaterialTheme.typography.titleMedium)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val faceCleanActive = state.skinCleanStrength >= 0.5f
        SelectablePill(
            label = if (faceCleanActive) "Ten Curat Activ ✓" else "Curăță Ten Automat",
            selected = faceCleanActive,
            onClick = {
                onUpdateState {
                    if (faceCleanActive) {
                        it.copy(skinCleanStrength = 0f, skinSmoothStrength = 0f)
                    } else {
                        it.copy(skinCleanStrength = 0.80f, skinSmoothStrength = 0.25f)
                    }
                }
            },
            accentColor = EmeraldOk,
            testTag = "photo_quick_face_clean_pill",
            modifier = Modifier.weight(1f)
        )

        val bwRestoreActive = state.colorizeStrength >= 0.4f || state.oldPhotoRestoreStrength >= 0.4f
        SelectablePill(
            label = if (bwRestoreActive) "Colorizare B&W Activă ✓" else "Colorizează Poză Veche",
            selected = bwRestoreActive,
            onClick = {
                onUpdateState {
                    if (bwRestoreActive) {
                        it.copy(colorizeStrength = 0f, oldPhotoRestoreStrength = 0f)
                    } else {
                        it.copy(
                            colorizeStrength = 0.88f,
                            oldPhotoRestoreStrength = 0.72f,
                            sharpness = it.sharpness.coerceAtLeast(0.50f)
                        )
                    }
                }
            },
            accentColor = HdrAmber,
            testTag = "photo_quick_bw_colorize_pill",
            modifier = Modifier.weight(1f)
        )
    }

    ProSliderControl(
        label = "Eliminare Puncte Negre & Imperfecțiuni",
        valueText = "${(state.skinCleanStrength * 100).roundToInt()}%",
        value = state.skinCleanStrength,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(skinCleanStrength = v) } },
        accentColor = EmeraldOk,
        testTag = "photo_slider_skin_clean"
    )
    ProSliderControl(
        label = "Netezire Fină Ten (Păstrează Ochii)",
        valueText = "${(state.skinSmoothStrength * 100).roundToInt()}%",
        value = state.skinSmoothStrength,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(skinSmoothStrength = v) } },
        accentColor = DolbyCyan,
        testTag = "photo_slider_skin_smooth"
    )

    // Interactive Tap-to-Heal Card
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceHigh,
        border = BorderStroke(
            1.dp,
            if (state.spotHealMode) EmeraldOk.copy(alpha = 0.7f) else StudioBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.TouchApp, contentDescription = null, tint = EmeraldOk)
                    Column {
                        Text("Corector Punctual (Atinge pe Față)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = if (state.spotHealMode) {
                                "Atinge direct pe orice punct din poză pentru a-l șterge"
                            } else {
                                "Activează pentru a șterge manual orice pată sau punct"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = state.spotHealMode,
                    onCheckedChange = { checked ->
                        onUpdateState { it.copy(spotHealMode = checked) }
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = EmeraldOk),
                    modifier = Modifier.testTag("photo_spot_heal_switch")
                )
            }

            if (state.spotHealMode || state.healSpots.isNotEmpty()) {
                ProSliderControl(
                    label = "Mărime Zonă Corectată",
                    valueText = when {
                        state.spotHealBrushRadius < 0.024f -> "Mic"
                        state.spotHealBrushRadius < 0.045f -> "Mediu"
                        else -> "Mare"
                    },
                    value = state.spotHealBrushRadius,
                    valueRange = 0.015f..0.070f,
                    onValueChange = { v -> onUpdateState { it.copy(spotHealBrushRadius = v) } },
                    accentColor = EmeraldOk,
                    testTag = "photo_slider_brush_radius"
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryBadge(
                        label = "${state.healSpots.size} puncte șterse",
                        accentColor = DolbyCyan
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = onUndoSpot,
                            enabled = state.healSpots.isNotEmpty(),
                            modifier = Modifier.testTag("photo_spot_undo_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Înapoi")
                        }
                        TextButton(
                            onClick = onClearSpots,
                            enabled = state.healSpots.isNotEmpty(),
                            modifier = Modifier.testTag("photo_spot_clear_button")
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Șterge Tot")
                        }
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(4.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = HdrAmber)
        Text("Poză Veche Alb-Negru → Color & Restaurare", style = MaterialTheme.typography.titleMedium)
    }

    ProSliderControl(
        label = "Colorizare Alb-Negru → Culori",
        valueText = "${(state.colorizeStrength * 100).roundToInt()}%",
        value = state.colorizeStrength,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(colorizeStrength = v) } },
        accentColor = HdrAmber,
        testTag = "photo_slider_colorize"
    )

    if (state.colorizeStrength > 0.02f) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ColorizeStyle.entries) { style ->
                SelectablePill(
                    label = style.label,
                    selected = state.colorizeStyle == style,
                    onClick = { onUpdateState { it.copy(colorizeStyle = style) } },
                    accentColor = HdrAmber,
                    testTag = "photo_colorize_style_${style.name}"
                )
            }
        }
    }

    ProSliderControl(
        label = "Restaurare Poză Veche (Zgârieturi & Contrast)",
        valueText = "${(state.oldPhotoRestoreStrength * 100).roundToInt()}%",
        value = state.oldPhotoRestoreStrength,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(oldPhotoRestoreStrength = v) } },
        accentColor = DolbyCyan,
        testTag = "photo_slider_old_restore"
    )
}

@Composable
fun PhotoLightHdrPanel(
    state: PhotoEditState,
    onUpdateState: ((PhotoEditState) -> PhotoEditState) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.HdrOn, contentDescription = null, tint = HdrAmber)
        Text("Dinamică Ultra HDR & Lumină", style = MaterialTheme.typography.titleMedium)
    }

    ProSliderControl(
        label = "Claritate & Detalii 4K (Unsharp)",
        valueText = "${(state.sharpness * 100).roundToInt()}%",
        value = state.sharpness,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, sharpness = v) } },
        accentColor = EmeraldOk,
        testTag = "photo_slider_sharpness"
    )
    ProSliderControl(
        label = "Ultra HDR Gainmap Boost",
        valueText = "${(state.hdrGainBoost * 100).roundToInt()}%",
        value = state.hdrGainBoost,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, hdrGainBoost = v) } },
        accentColor = HdrAmber,
        testTag = "photo_slider_hdr_gain"
    )
    ProSliderControl(
        label = "Expunere",
        valueText = "${(state.exposure * 100).roundToInt()}%",
        value = state.exposure,
        valueRange = -1f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, exposure = v) } },
        accentColor = DolbyCyan,
        testTag = "photo_slider_exposure"
    )
    ProSliderControl(
        label = "Contrast",
        valueText = "${(state.contrast * 100).roundToInt()}%",
        value = state.contrast,
        valueRange = 0.5f..1.8f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, contrast = v) } },
        accentColor = DolbyCyan,
        testTag = "photo_slider_contrast"
    )
    ProSliderControl(
        label = "Vinietare Cinema",
        valueText = "${(state.vignette * 100).roundToInt()}%",
        value = state.vignette,
        valueRange = 0f..1f,
        onValueChange = { v -> onUpdateState { it.copy(upscaleMode = UpscaleMode.MANUAL, vignette = v) } },
        accentColor = HdrAmber,
        testTag = "photo_slider_vignette"
    )
}

@Composable
fun PhotoColorLutPanel(
    state: PhotoEditState,
    onUpdateState: ((PhotoEditState) -> PhotoEditState) -> Unit,
    onApplyLut: (ColorLutPreset) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Palette, contentDescription = null, tint = DolbyCyan)
        Text("Stiluri & Balans de Alb", style = MaterialTheme.typography.titleMedium)
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ColorLutPreset.entries) { preset ->
            SelectablePill(
                label = preset.label,
                selected = state.lutPreset == preset,
                onClick = { onApplyLut(preset) },
                accentColor = DolbyCyan,
                testTag = "photo_lut_${preset.name}"
            )
        }
    }

    ProSliderControl(
        label = "Saturație",
        valueText = "${(state.saturation * 100).roundToInt()}%",
        value = state.saturation,
        valueRange = 0f..2f,
        onValueChange = { v -> onUpdateState { it.copy(saturation = v) } },
        accentColor = DolbyCyan,
        testTag = "photo_slider_saturation"
    )
    ProSliderControl(
        label = "Temperatură (Cald / Rece)",
        valueText = "${(state.warmth * 100).roundToInt()}",
        value = state.warmth,
        valueRange = -1f..1f,
        onValueChange = { v -> onUpdateState { it.copy(warmth = v) } },
        accentColor = HdrAmber,
        testTag = "photo_slider_warmth"
    )
    ProSliderControl(
        label = "Tintă (Verde / Magenta)",
        valueText = "${(state.tint * 100).roundToInt()}",
        value = state.tint,
        valueRange = -1f..1f,
        onValueChange = { v -> onUpdateState { it.copy(tint = v) } },
        accentColor = DolbyCyan,
        testTag = "photo_slider_tint"
    )
}

@Composable
fun PhotoGeometryPanel(
    state: PhotoEditState,
    onUpdateState: ((PhotoEditState) -> PhotoEditState) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = {
                onUpdateState { it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360) }
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("photo_rotate_button")
        ) {
            Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = stringResource(R.string.cd_rotate))
            Spacer(Modifier.width(6.dp))
            Text("Rotește (${state.rotationDegrees}°)")
        }
        OutlinedButton(
            onClick = {
                onUpdateState { it.copy(flipHorizontal = !it.flipHorizontal) }
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("photo_flip_button")
        ) {
            Icon(Icons.Rounded.Flip, contentDescription = stringResource(R.string.cd_flip))
            Spacer(Modifier.width(6.dp))
            Text(if (state.flipHorizontal) "Oglindit" else "Oglindește")
        }
    }

    Text("Decupare Cadru (Aspect Crop)", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(VideoAspectPreset.entries) { ratio ->
            SelectablePill(
                label = ratio.label,
                selected = state.aspectPreset == ratio,
                onClick = { onUpdateState { it.copy(aspectPreset = ratio) } },
                accentColor = DolbyCyan,
                testTag = "photo_aspect_${ratio.name}"
            )
        }
    }
}

@Composable
fun PhotoExportConfigPanel(
    state: PhotoEditState,
    onUpdateState: ((PhotoEditState) -> PhotoEditState) -> Unit,
    onExport: () -> Unit
) {
    Text("Format Export (Toate Formatele)", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(PhotoExportFormat.entries) { fmt ->
            SelectablePill(
                label = fmt.label,
                selected = state.exportFormat == fmt,
                onClick = { onUpdateState { it.copy(exportFormat = fmt) } },
                accentColor = DolbyCyan,
                testTag = "photo_export_fmt_${fmt.name}"
            )
        }
    }

    Text("Rezoluție Export", style = MaterialTheme.typography.titleSmall)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(PhotoResolutionPreset.entries) { res ->
            SelectablePill(
                label = res.label,
                selected = state.resolutionPreset == res,
                onClick = { onUpdateState { it.copy(resolutionPreset = res) } },
                accentColor = HdrAmber,
                testTag = "photo_export_res_${res.name}"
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
            .testTag("photo_main_export_button")
    ) {
        Icon(Icons.Rounded.FileDownload, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Salvează ${state.resolutionPreset.label} (${state.exportFormat.extension.uppercase()})",
            fontWeight = FontWeight.Bold
        )
    }
}
