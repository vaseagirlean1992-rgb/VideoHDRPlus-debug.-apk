package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DeviceCapabilities
import com.example.model.MediaKind
import com.example.model.RecentProjectRecord
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.shareExportedUri
import com.example.ui.theme.CinemaCoral
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh

@Composable
fun StudioHomeScreen(
    capabilities: DeviceCapabilities,
    recentProjects: List<RecentProjectRecord>,
    isBusy: Boolean,
    onPickVideoGallery: () -> Unit,
    onCompress4GbTo2Gb: () -> Unit,
    onPickPhotoGallery: () -> Unit,
    onFaceCleanPhoto: () -> Unit,
    onRestoreBwPhoto: () -> Unit,
    onPickAnyFormat: () -> Unit,
    onPickAudioAtmos: () -> Unit,
    onLaunchDemoVideo: () -> Unit,
    onLaunchDemo480pVideo: () -> Unit,
    onLaunchDemoPhoto: () -> Unit,
    onLaunchDemoAudio: () -> Unit,
    onOpenRecent: (RecentProjectRecord) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 820.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                StudioHeroCard(
                    isBusy = isBusy,
                    onPickVideo = onPickVideoGallery,
                    onPickPhoto = onPickPhotoGallery
                )
            }

            item {
                Text(
                    text = "Instrumente Rapide",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioToolTile(
                        title = "Upscale 480p → 3840×2160p (Automat / Manual)",
                        subtitle = "Transformă automat video sau film de calitate joasă în 4K UHD HDR10+ & Atmos",
                        icon = Icons.Rounded.HdrOn,
                        accent = EmeraldOk,
                        testTag = "home_upscale_480p_tile",
                        onClick = onPickVideoGallery,
                        modifier = Modifier.fillMaxWidth()
                    )
                    StudioToolTile(
                        title = "Compresie 4+ GB → ≤ 2 GB (Fără Pierdere)",
                        subtitle = "Reduce filme mari de 4 GB+ la ≤ 2 GB cu HEVC VBR păstrând calitatea 4K HDR",
                        icon = Icons.Rounded.Compress,
                        accent = DolbyCyan,
                        testTag = "home_compress_4gb_2gb_tile",
                        onClick = onCompress4GbTo2Gb,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StudioToolTile(
                            title = "Curățare Ten",
                            subtitle = "Șterge puncte & pete",
                            icon = Icons.Rounded.FaceRetouchingNatural,
                            accent = EmeraldOk,
                            testTag = "home_face_clean_tile",
                            onClick = onFaceCleanPhoto,
                            modifier = Modifier.weight(1f)
                        )
                        StudioToolTile(
                            title = "Poză Veche → Color",
                            subtitle = "Colorizare B&W & 4K",
                            icon = Icons.Rounded.AutoFixHigh,
                            accent = HdrAmber,
                            testTag = "home_restore_bw_tile",
                            onClick = onRestoreBwPhoto,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    StudioToolTile(
                        title = "Audio Dolby Atmos (123 → 320+ kbps · Fără Zgomot)",
                        subtitle = "MP3, AAC, WAV, FLAC, OGG, Video → 320/512 kbps & Lossless fără zgomot ambiental",
                        icon = Icons.Rounded.GraphicEq,
                        accent = DolbyCyan,
                        testTag = "home_audio_atmos_tile",
                        onClick = onPickAudioAtmos,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StudioToolTile(
                            title = "Orice Format",
                            subtitle = "MKV, MOV, AV1, FLAC, DNG",
                            icon = Icons.Rounded.FolderOpen,
                            accent = DolbyCyan,
                            testTag = "home_all_formats_tile",
                            onClick = onPickAnyFormat,
                            modifier = Modifier.weight(1f)
                        )
                        StudioToolTile(
                            title = "Demo Audio 320+",
                            subtitle = "123 kbps + Zgomot → Atmos",
                            icon = Icons.Rounded.PlayCircleOutline,
                            accent = EmeraldOk,
                            testTag = "home_demo_audio_tile",
                            onClick = onLaunchDemoAudio,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StudioToolTile(
                            title = "Test 480p → 4K",
                            subtitle = "Clip demo 480p upscalat",
                            icon = Icons.Rounded.PlayCircleOutline,
                            accent = HdrAmber,
                            testTag = "home_demo_480p_tile",
                            onClick = onLaunchDemo480pVideo,
                            modifier = Modifier.weight(1f)
                        )
                        StudioToolTile(
                            title = stringResource(R.string.action_demo_video),
                            subtitle = "Clip demo 1080p → 4K",
                            icon = Icons.Rounded.MovieCreation,
                            accent = HdrAmber,
                            testTag = "home_demo_video_tile",
                            onClick = onLaunchDemoVideo,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    StudioToolTile(
                        title = stringResource(R.string.action_demo_photo),
                        subtitle = "Scenă alpină Ultra HDR",
                        icon = Icons.Rounded.AutoAwesome,
                        accent = CinemaCoral,
                        testTag = "home_demo_photo_tile",
                        onClick = onLaunchDemoPhoto,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item {
                Text(
                    text = stringResource(R.string.section_capabilities),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        CapabilityChip(
                            label = "Max Video HW: ${capabilities.maxHardwareVideoWidth}×${capabilities.maxHardwareVideoHeight}p",
                            active = true,
                            accent = EmeraldOk
                        )
                    }
                    item {
                        CapabilityChip(
                            label = "HEVC 4K",
                            active = capabilities.supports4kHevcEncode,
                            accent = HdrAmber
                        )
                    }
                    item {
                        CapabilityChip(
                            label = "HDR10 10-bit",
                            active = capabilities.supportsHdr10Encode,
                            accent = HdrAmber
                        )
                    }
                    item {
                        CapabilityChip(
                            label = if (capabilities.spatialAudioEnabled) "Spatial Atmos Activ" else "Atmos DSP Engine",
                            active = true,
                            accent = DolbyCyan
                        )
                    }
                    item {
                        CapabilityChip(
                            label = "Ultra HDR Gainmap",
                            active = capabilities.supportsUltraHdrGainmap,
                            accent = EmeraldOk
                        )
                    }
                    item {
                        CapabilityChip(
                            label = "Codec AV1",
                            active = capabilities.supportsAv1Encode,
                            accent = CinemaCoral
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.section_recent_exports),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    if (recentProjects.isNotEmpty()) {
                        TextButton(
                            onClick = onClearHistory,
                            modifier = Modifier.testTag("clear_history_button")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Șterge")
                        }
                    }
                }
            }

            if (recentProjects.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = StudioSurface,
                        border = BorderStroke(1.dp, StudioBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = HdrAmber,
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = stringResource(R.string.empty_recent_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.empty_recent_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(recentProjects, key = { it.id }) { item ->
                    RecentExportRow(
                        record = item,
                        onOpen = { onOpenRecent(item) },
                        onShare = {
                            shareExportedUri(
                                context = context,
                                uri = Uri.parse(item.uriString),
                                isVideo = item.kind == MediaKind.VIDEO.name,
                                isAudio = item.kind == MediaKind.AUDIO.name
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioHeroCard(
    isBusy: Boolean,
    onPickVideo: () -> Unit,
    onPickPhoto: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_studio_hero_1796504288176),
                contentDescription = stringResource(R.string.cd_studio_hero),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ObsidianBg.copy(alpha = 0.25f),
                                ObsidianBg.copy(alpha = 0.80f),
                                StudioSurface
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryBadge(label = "4K HDR10+", accentColor = HdrAmber)
                    TelemetryBadge(label = "DOLBY ATMOS", accentColor = DolbyCyan)
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = HdrAmber
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = stringResource(R.string.studio_hero_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = stringResource(R.string.studio_hero_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onPickVideo,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HdrAmber,
                            contentColor = ObsidianBg
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("hero_pick_video_button")
                    ) {
                        Icon(Icons.Rounded.MovieCreation, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_edit_video),
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = onPickPhoto,
                        border = BorderStroke(1.dp, DolbyCyan.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DolbyCyan),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("hero_pick_photo_button")
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_edit_photo),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioToolTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        color = StudioSurfaceHigh,
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CapabilityChip(
    label: String,
    active: Boolean,
    accent: Color
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) accent.copy(alpha = 0.14f) else StudioSurface,
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.5f) else StudioBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (active) Icons.Rounded.HdrOn else Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RecentExportRow(
    record: RecentProjectRecord,
    onOpen: () -> Unit,
    onShare: () -> Unit
) {
    val isVideo = record.kind == MediaKind.VIDEO.name
    val isAudio = record.kind == MediaKind.AUDIO.name
    val accent = when {
        isVideo -> HdrAmber
        isAudio -> EmeraldOk
        else -> DolbyCyan
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .testTag("recent_item_${record.id}"),
        shape = RoundedCornerShape(16.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        isVideo -> Icons.Rounded.MovieCreation
                        isAudio -> Icons.Rounded.GraphicEq
                        else -> Icons.Rounded.PhotoLibrary
                    },
                    contentDescription = null,
                    tint = accent
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TelemetryBadge(
                        label = record.badge,
                        accentColor = accent
                    )
                    TelemetryBadge(
                        label = record.resolutionLabel,
                        accentColor = DolbyCyan
                    )
                }
            }
            IconButton(
                onClick = onShare,
                modifier = Modifier.testTag("share_recent_${record.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = stringResource(R.string.btn_share),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
