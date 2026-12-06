package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.InspectedMediaInfo
import com.example.model.MediaKind
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.formatDurationMs
import com.example.ui.components.formatFileSize
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh

@Composable
fun FormatInspectorScreen(
    inspectedInfo: InspectedMediaInfo?,
    onPickAnyMedia: () -> Unit,
    onEditInVideoStudio: (InspectedMediaInfo) -> Unit,
    onEditInPhotoStudio: (InspectedMediaInfo) -> Unit,
    onEditInAudioStudio: (InspectedMediaInfo) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 820.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = StudioSurface,
                    border = BorderStroke(1.dp, StudioBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TelemetryBadge(label = "TOATE FORMATELE", accentColor = DolbyCyan)
                            TelemetryBadge(label = "4K HDR · ATMOS", accentColor = HdrAmber)
                        }
                        Text(
                            text = stringResource(R.string.inspector_empty_title),
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = stringResource(R.string.inspector_empty_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onPickAnyMedia,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DolbyCyan,
                                contentColor = ObsidianBg
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("inspector_pick_file_button")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Selectează Orice Fișier Video / Foto / Audio",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (inspectedInfo != null) {
                item {
                    InspectedDetailsCard(
                        info = inspectedInfo,
                        onOpenEditor = {
                            when (inspectedInfo.mediaKind) {
                                MediaKind.PHOTO -> onEditInPhotoStudio(inspectedInfo)
                                MediaKind.VIDEO -> onEditInVideoStudio(inspectedInfo)
                                MediaKind.AUDIO -> onEditInAudioStudio(inspectedInfo)
                            }
                        },
                        onOpenAudioExtractor = { onEditInAudioStudio(inspectedInfo) }
                    )
                }
            }

            item {
                SupportedFormatsMatrixCard()
            }
        }
    }
}

@Composable
private fun InspectedDetailsCard(
    info: InspectedMediaInfo,
    onOpenEditor: () -> Unit,
    onOpenAudioExtractor: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = StudioSurfaceHigh,
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = info.displayName,
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "${info.containerFormat} · ${formatFileSize(info.fileSizeBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TelemetryBadge(
                    label = info.hdrProfile.label,
                    accentColor = if (info.hdrProfile.isHdr) HdrAmber else DolbyCyan
                )
            }

            HorizontalDivider(color = StudioBorder)

            if (info.mediaKind != MediaKind.AUDIO) {
                SpecRow("Rezoluție", if (info.width > 0) "${info.width} × ${info.height} px" else "-")
                SpecRow("Codec Video", info.videoCodec)
                SpecRow("Profil Culoare", "${info.colorStandardLabel} (${info.bitDepthLabel})")
                if (info.mediaKind == MediaKind.VIDEO) {
                    SpecRow("Durată & FPS", "${formatDurationMs(info.durationMs)} · ${if (info.frameRate > 0f) "${info.frameRate.toInt()} fps" else "Variabil"}")
                }
                if (info.hasUltraHdrGainmap) {
                    SpecRow("Ultra HDR", "Gainmap 10-bit detectat")
                }
            }

            if (info.audioChannels > 0) {
                HorizontalDivider(color = StudioBorder)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (info.isDolbyAtmosOrMultiChannel) Icons.Rounded.SurroundSound else Icons.Rounded.AudioFile,
                        contentDescription = null,
                        tint = DolbyCyan
                    )
                    Text(
                        text = if (info.isDolbyAtmosOrMultiChannel) "Pistă Multi-Canal / Dolby Detectată" else "Pistă Audio",
                        style = MaterialTheme.typography.titleSmall,
                        color = DolbyCyan
                    )
                }
                SpecRow("Codec Audio", info.audioCodec)
                SpecRow("Canale & Rată", "${info.audioChannels} ch · ${info.audioSampleRateHz} Hz")
                if (info.audioBitrateBps > 0) {
                    SpecRow("Bitrate Audio", "${info.audioBitrateBps / 1000} kbps")
                }
            }

            Button(
                onClick = onOpenEditor,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (info.mediaKind == MediaKind.AUDIO) DolbyCyan else HdrAmber,
                    contentColor = ObsidianBg
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("inspector_open_in_editor_button")
            ) {
                Icon(
                    imageVector = when (info.mediaKind) {
                        MediaKind.PHOTO -> Icons.Rounded.PhotoLibrary
                        MediaKind.VIDEO -> Icons.Rounded.MovieCreation
                        MediaKind.AUDIO -> Icons.Rounded.GraphicEq
                    },
                    contentDescription = null
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when (info.mediaKind) {
                        MediaKind.PHOTO -> "Deschide în Studio Foto HDR"
                        MediaKind.VIDEO -> "Deschide în Studio Video 4K"
                        MediaKind.AUDIO -> "Masterizează în Studio Audio Atmos"
                    },
                    fontWeight = FontWeight.Bold
                )
            }

            if (info.mediaKind == MediaKind.VIDEO && info.audioChannels > 0) {
                OutlinedButton(
                    onClick = onOpenAudioExtractor,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("inspector_extract_audio_button")
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Extrage & Masterizează Audio Dolby Atmos")
                }
            }
        }
    }
}

@Composable
private fun SpecRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SupportedFormatsMatrixCard() {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.HdrOn, contentDescription = null, tint = HdrAmber)
                Text(
                    text = "Matrice Formate Suportate",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            FormatRow("Video 4K / 8K", "MP4, MKV, MOV, WebM, 3GP · HEVC H.265, H.264, AV1, VP9", HdrAmber)
            FormatRow("Dinamică HDR", "HDR10 (PQ), HLG BT.2020, Dolby Vision Profile 8, Tone-Map", HdrAmber)
            FormatRow("Foto & RAW", "Ultra HDR Gainmap JPEG, HEIC/HEIF, PNG, WebP, DNG Preview", EmeraldOk)
            FormatRow("Audio & Spatial", "MP3 Dolby Atmos (320 kbps), E-AC-3 JOC, AC-4, AC-3, AAC, FLAC, WAV, Opus", DolbyCyan)
        }
    }
}

@Composable
private fun FormatRow(title: String, detail: String, accent: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = accent
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
