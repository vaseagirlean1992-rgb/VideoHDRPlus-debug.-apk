package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.media.PhotoProcessor
import com.example.model.ColorLutPreset
import com.example.model.InspectedMediaInfo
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
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh
import kotlin.math.roundToInt

@Composable
fun PhotoEditorScreen(
    state: PhotoEditState,
    info: InspectedMediaInfo?,
    previewBitmap: Bitmap?,
    hasGainmap: Boolean,
    onPickPhotoGallery: () -> Unit,
    onPickAnyPhotoFormat: () -> Unit,
    onLaunchDemoPhoto: () -> Unit,
    onSetUpscaleMode: (UpscaleMode) -> Unit,
    onUpdateState: ((PhotoEditState) -> PhotoEditState) -> Unit,
    onApplyLut: (ColorLutPreset) -> Unit,
    onReset: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.sourceUri == null || previewBitmap == null) {
        PhotoEmptyLauncher(
            onPickPhotoGallery = onPickPhotoGallery,
            onPickAnyPhotoFormat = onPickAnyPhotoFormat,
            onLaunchDemoPhoto = onLaunchDemoPhoto,
            modifier = modifier
        )
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var showOriginal by remember { mutableStateOf(false) }

    val colorMatrix = remember(state) {
        ColorMatrix(PhotoProcessor.buildColorMatrix(state).array)
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 860.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.sourceName.ifBlank { "Proiect Foto HDR" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TelemetryBadge(
                            label = if (hasGainmap) "ULTRA HDR GAINMAP" else "HDR GRADE",
                            accentColor = if (hasGainmap) EmeraldOk else HdrAmber
                        )
                        if (info != null && info.width > 0) {
                            TelemetryBadge(
                                label = "${info.width}×${info.height}",
                                accentColor = DolbyCyan
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onReset,
                        modifier = Modifier.testTag("photo_reset_button")
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = stringResource(R.string.btn_reset))
                    }
                    Button(
                        onClick = onExport,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DolbyCyan,
                            contentColor = ObsidianBg
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .testTag("photo_top_export_button")
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Salvează", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Live Photo Preview Canvas with Hold-to-Compare
            val frameRatio = state.aspectPreset.ratio ?: (previewBitmap.width.toFloat() / previewBitmap.height.coerceAtLeast(1).toFloat())
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(290.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(ObsidianBg)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                showOriginal = true
                                tryAwaitRelease()
                                showOriginal = false
                            }
                        )
                    }
                    .testTag("photo_preview_canvas"),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = previewBitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.cd_photo_preview),
                    contentScale = ContentScale.Crop,
                    colorFilter = if (showOriginal) null else ColorFilter.colorMatrix(colorMatrix),
                    modifier = Modifier
                        .aspectRatio(frameRatio.coerceIn(0.45f, 2.3f))
                        .clip(RoundedCornerShape(10.dp))
                        .graphicsLayer {
                            rotationZ = state.rotationDegrees.toFloat()
                            scaleX = if (state.flipHorizontal) -1f else 1f
                        }
                )

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ObsidianBg.copy(alpha = 0.72f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Compare,
                            contentDescription = stringResource(R.string.cd_compare),
                            tint = if (showOriginal) HdrAmber else DolbyCyan,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (showOriginal) "ORIGINAL" else stringResource(R.string.hold_to_compare),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (showOriginal) HdrAmber else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${state.resolutionPreset.label} · ${state.exportFormat.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = DolbyCyan
                )
                TextButton(
                    onClick = onPickPhotoGallery,
                    modifier = Modifier.testTag("photo_switch_source_button")
                ) {
                    Text("Altă Fotografie")
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioSurfaceHigh,
                border = BorderStroke(
                    1.dp,
                    if (state.upscaleMode == UpscaleMode.AUTO) DolbyCyan.copy(alpha = 0.6f) else HdrAmber.copy(alpha = 0.6f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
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
                        val srcRes = if (state.sourceWidth > 0 && state.sourceHeight > 0) {
                            "${state.sourceWidth}×${state.sourceHeight}px"
                        } else {
                            "Imagine SD/HD"
                        }
                        TelemetryBadge(
                            label = "$srcRes → 4K (3840px)",
                            accentColor = EmeraldOk
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SelectablePill(
                                label = "Automat",
                                selected = state.upscaleMode == UpscaleMode.AUTO,
                                onClick = { onSetUpscaleMode(UpscaleMode.AUTO) },
                                accentColor = DolbyCyan,
                                testTag = "photo_mode_auto_pill"
                            )
                            SelectablePill(
                                label = "Manual",
                                selected = state.upscaleMode == UpscaleMode.MANUAL,
                                onClick = { onSetUpscaleMode(UpscaleMode.MANUAL) },
                                accentColor = HdrAmber,
                                testTag = "photo_mode_manual_pill"
                            )
                        }
                    }
                    if (state.autoUpscaleSummary.isNotBlank()) {
                        Text(
                            text = if (state.upscaleMode == UpscaleMode.AUTO) {
                                state.autoUpscaleSummary
                            } else {
                                "Mod Manual activ: controlezi claritatea 4K (${(state.sharpness * 100).toInt()}%), expunerea și formatul."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val tabs = listOf("Lumină HDR", "Culoare & LUT", "Geometrie", "Export 4K")
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = StudioSurface,
                contentColor = DolbyCyan,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                        color = DolbyCyan
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("photo_tab_$index")
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    0 -> PhotoLightHdrPanel(state, onUpdateState)
                    1 -> PhotoColorLutPanel(state, onUpdateState, onApplyLut)
                    2 -> PhotoGeometryPanel(state, onUpdateState)
                    else -> PhotoExportConfigPanel(state, onUpdateState, onExport)
                }
            }
        }
    }
}

@Composable
private fun PhotoLightHdrPanel(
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
private fun PhotoColorLutPanel(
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
private fun PhotoGeometryPanel(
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
private fun PhotoExportConfigPanel(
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

@Composable
private fun PhotoEmptyLauncher(
    onPickPhotoGallery: () -> Unit,
    onPickAnyPhotoFormat: () -> Unit,
    onLaunchDemoPhoto: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioBorder),
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(DolbyCyan.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        tint = DolbyCyan,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.photo_empty_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = stringResource(R.string.photo_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onPickPhotoGallery,
                    colors = ButtonDefaults.buttonColors(containerColor = DolbyCyan, contentColor = ObsidianBg),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("photo_empty_pick_gallery")
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_pick_photo_gallery), fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onPickAnyPhotoFormat,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("photo_empty_pick_any")
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_pick_any_photo))
                }
                TextButton(
                    onClick = onLaunchDemoPhoto,
                    modifier = Modifier.testTag("photo_empty_demo_button")
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = HdrAmber)
                    Spacer(Modifier.width(6.dp))
                    Text("Încarcă Foto Demo HDR", color = HdrAmber)
                }
            }
        }
    }
}
