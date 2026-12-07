package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ExportUiState
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurfaceHigh
import com.example.ui.theme.StudioSurfaceHighest
import kotlin.math.roundToInt

@Composable
fun TelemetryBadge(
    label: String,
    accentColor: Color = HdrAmber,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = accentColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun ProSliderControl(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    accentColor: Color = HdrAmber,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = accentColor
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag),
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = StudioSurfaceHighest
            )
        )
    }
}

@Composable
fun SelectablePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    accentColor: Color = HdrAmber,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accentColor.copy(alpha = 0.18f) else StudioSurfaceHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) accentColor else StudioBorder
        )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SpatialSpectrumVisualizer(
    spatialWidth: Float,
    bassBoostDb: Float,
    clarityDb: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(StudioSurfaceHigh)
            .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
    ) {
        val barCount = 28
        val stepX = size.width / (barCount + 1)
        val centerY = size.height / 2f
        val maxHalfH = size.height * 0.40f

        for (i in 0 until barCount) {
            val normPos = i.toFloat() / (barCount - 1).toFloat()
            val bassWeight = (1f - normPos).coerceIn(0f, 1f) * (bassBoostDb / 9f).coerceIn(0f, 1f)
            val clarityWeight = normPos * (clarityDb / 9f).coerceIn(0f, 1f)
            val stageWave = kotlin.math.sin((normPos * Math.PI * 2.5)).toFloat().let { kotlin.math.abs(it) }
            val amplitude = if (!enabled) {
                0.08f
            } else {
                (0.20f + spatialWidth * 0.38f * stageWave + bassWeight * 0.35f + clarityWeight * 0.30f)
                    .coerceIn(0.12f, 0.96f)
            }
            val barH = maxHalfH * amplitude
            val x = stepX * (i + 1)
            val color = if (!enabled) {
                Color.Gray.copy(alpha = 0.4f)
            } else if (normPos < 0.45f) {
                DolbyCyan
            } else {
                HdrAmber
            }
            drawLine(
                color = color,
                start = Offset(x, centerY - barH),
                end = Offset(x, centerY + barH),
                strokeWidth = 5f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun ExportStatusDialog(
    state: ExportUiState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onShare: (Uri, Boolean, Boolean) -> Unit
) {
    AnimatedVisibility(visible = state !is ExportUiState.Idle) {
        when (state) {
            is ExportUiState.Processing -> {
                AlertDialog(
                    onDismissRequest = {},
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    title = {
                        Text(
                            text = "Export în desfășurare",
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = state.stageLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LinearProgressIndicator(
                                progress = { state.progressPercent / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                                color = HdrAmber,
                                trackColor = StudioSurfaceHighest
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${state.progressPercent}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HdrAmber
                                )
                                if (state.etaLabel.isNotBlank()) {
                                    Text(
                                        text = state.etaLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = DolbyCyan
                                    )
                                }
                            }
                            Text(
                                text = "Ecran menținut activ · Continuă și în fundal",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldOk
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.testTag("cancel_export_button")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Anulează")
                        }
                    }
                )
            }
            is ExportUiState.Success -> {
                AlertDialog(
                    onDismissRequest = onDismiss,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = EmeraldOk,
                            modifier = Modifier.size(40.dp)
                        )
                    },
                    title = {
                        Text(
                            text = "Salvat în Galerie",
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = state.fileName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            TelemetryBadge(label = state.summary, accentColor = DolbyCyan)
                            if (state.detailNote.isNotBlank()) {
                                Text(
                                    text = state.detailNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = { onShare(state.outputUri, state.isVideo, state.isAudio) },
                            colors = ButtonDefaults.buttonColors(containerColor = HdrAmber),
                            modifier = Modifier.testTag("share_export_button")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Distribuie")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("close_export_dialog_button")
                        ) {
                            Text("Gata")
                        }
                    }
                )
            }
            is ExportUiState.Error -> {
                AlertDialog(
                    onDismissRequest = onDismiss,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(36.dp)
                        )
                    },
                    title = { Text("Eroare la procesare") },
                    text = {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("dismiss_export_error_button")
                        ) {
                            Text("Închide")
                        }
                    }
                )
            }
            ExportUiState.Idle -> Unit
        }
    }
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%02d:%02d".format(mins, secs)
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "-"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) "${((mb * 10.0).roundToInt() / 10.0)} MB" else "${(bytes / 1024L)} KB"
}

fun shareExportedUri(context: Context, uri: Uri, isVideo: Boolean, isAudio: Boolean = false) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = when {
            isAudio -> "audio/*"
            isVideo -> "video/*"
            else -> "image/*"
        }
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Distribuie din Video HDR+"))
}
