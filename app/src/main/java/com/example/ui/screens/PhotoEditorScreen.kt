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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.media.PhotoProcessor
import com.example.model.ColorLutPreset
import com.example.model.InspectedMediaInfo
import com.example.model.PhotoEditState
import com.example.model.UpscaleMode
import com.example.ui.components.SelectablePill
import com.example.ui.components.TelemetryBadge
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh

@Composable
fun PhotoEditorScreen(
    state: PhotoEditState,
    info: InspectedMediaInfo?,
    originalPreviewBitmap: Bitmap?,
    previewBitmap: Bitmap?,
    hasGainmap: Boolean,
    onPickPhotoGallery: () -> Unit,
    onPickAnyPhotoFormat: () -> Unit,
    onLaunchDemoPhoto: () -> Unit,
    onSetUpscaleMode: (UpscaleMode) -> Unit,
    onUpdateState: ((PhotoEditState) -> PhotoEditState) -> Unit,
    onAddHealSpot: (Float, Float) -> Unit,
    onUndoHealSpot: () -> Unit,
    onClearHealSpots: () -> Unit,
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
    var imageBoxSize by remember { mutableStateOf(IntSize.Zero) }

    val colorMatrix = remember(state) {
        ColorMatrix(PhotoProcessor.buildColorMatrix(state).array)
    }

    val displayedBitmap = if (showOriginal) {
        originalPreviewBitmap ?: previewBitmap
    } else {
        previewBitmap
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
                            label = if (state.isMonochromeSource) {
                                "ALB-NEGRU → COLOR"
                            } else if (hasGainmap) {
                                "ULTRA HDR GAINMAP"
                            } else {
                                "HDR GRADE"
                            },
                            accentColor = if (state.isMonochromeSource) HdrAmber else if (hasGainmap) EmeraldOk else HdrAmber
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

            // Live Photo Preview Canvas with Tap-to-Heal or Hold-to-Compare
            val frameRatio = state.aspectPreset.ratio ?: (displayedBitmap.width.toFloat() / displayedBitmap.height.coerceAtLeast(1).toFloat())
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(310.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(ObsidianBg)
                    .testTag("photo_preview_canvas"),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = displayedBitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.cd_photo_preview),
                    contentScale = ContentScale.Crop,
                    colorFilter = if (showOriginal) null else ColorFilter.colorMatrix(colorMatrix),
                    modifier = Modifier
                        .aspectRatio(frameRatio.coerceIn(0.45f, 2.3f))
                        .clip(RoundedCornerShape(10.dp))
                        .onSizeChanged { imageBoxSize = it }
                        .pointerInput(state.spotHealMode, state.rotationDegrees, state.flipHorizontal) {
                            if (state.spotHealMode) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        val w = imageBoxSize.width.toFloat().coerceAtLeast(1f)
                                        val h = imageBoxSize.height.toFloat().coerceAtLeast(1f)
                                        var u = (offset.x / w).coerceIn(0f, 1f)
                                        var v = (offset.y / h).coerceIn(0f, 1f)
                                        if (state.flipHorizontal) u = 1f - u
                                        val (nx, ny) = when ((state.rotationDegrees % 360 + 360) % 360) {
                                            90 -> v to (1f - u)
                                            180 -> (1f - u) to (1f - v)
                                            270 -> (1f - v) to u
                                            else -> u to v
                                        }
                                        onAddHealSpot(nx, ny)
                                    }
                                )
                            } else {
                                detectTapGestures(
                                    onPress = {
                                        showOriginal = true
                                        tryAwaitRelease()
                                        showOriginal = false
                                    }
                                )
                            }
                        }
                        .graphicsLayer {
                            rotationZ = state.rotationDegrees.toFloat()
                            scaleX = if (state.flipHorizontal) -1f else 1f
                        }
                )

                if (state.spotHealMode) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = EmeraldOk.copy(alpha = 0.88f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Rounded.TouchApp,
                                contentDescription = null,
                                tint = ObsidianBg,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Atinge punctele de șters",
                                style = MaterialTheme.typography.labelSmall,
                                color = ObsidianBg,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Surface(
                    onClick = { showOriginal = !showOriginal },
                    shape = RoundedCornerShape(8.dp),
                    color = ObsidianBg.copy(alpha = 0.78f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .testTag("photo_compare_chip")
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
                            text = if (showOriginal) "ORIGINAL" else if (state.spotHealMode) "Vezi Original" else stringResource(R.string.hold_to_compare),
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
                                "Mod Manual activ: controlezi retușul tenului, colorizarea B&W, claritatea 4K și expunerea."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val tabs = listOf("Ten & B&W", "Lumină HDR", "Culoare & LUT", "Geometrie", "Export 4K")
            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                containerColor = StudioSurface,
                contentColor = DolbyCyan,
                edgePadding = 12.dp,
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
                    0 -> PhotoFaceAndRestorePanel(
                        state = state,
                        onUpdateState = onUpdateState,
                        onUndoSpot = onUndoHealSpot,
                        onClearSpots = onClearHealSpots
                    )
                    1 -> PhotoLightHdrPanel(state, onUpdateState)
                    2 -> PhotoColorLutPanel(state, onUpdateState, onApplyLut)
                    3 -> PhotoGeometryPanel(state, onUpdateState)
                    else -> PhotoExportConfigPanel(state, onUpdateState, onExport)
                }
            }
        }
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
