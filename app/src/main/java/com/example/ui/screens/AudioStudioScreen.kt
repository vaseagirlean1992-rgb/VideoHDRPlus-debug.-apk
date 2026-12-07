package com.example.ui.screens

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.example.R
import com.example.media.SpatialMasteringAudioProcessor
import com.example.model.AudioBitratePreset
import com.example.model.AudioEditState
import com.example.model.AudioExportFormat
import com.example.model.AudioSpatialPreset
import com.example.model.InspectedMediaInfo
import com.example.model.UpscaleMode
import com.example.ui.components.SelectablePill
import com.example.ui.components.SpatialSpectrumVisualizer
import com.example.ui.components.TelemetryBadge
import com.example.ui.components.formatDurationMs
import com.example.ui.theme.DolbyCyan
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.HdrAmber
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh
import com.example.ui.theme.StudioSurfaceHighest
import kotlinx.coroutines.delay

@UnstableApi
@Composable
fun AudioStudioScreen(
    state: AudioEditState,
    info: InspectedMediaInfo?,
    audioProcessor: SpatialMasteringAudioProcessor,
    isExporting: Boolean,
    onPickAudioFile: () -> Unit,
    onPickVideoAudioSource: () -> Unit,
    onLaunchDemoAudio: () -> Unit,
    onSetUpscaleMode: (UpscaleMode) -> Unit,
    onUpdateState: ((AudioEditState) -> AudioEditState) -> Unit,
    onApplyPreset: (AudioSpatialPreset) -> Unit,
    onReset: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.sourceUri == null) {
        AudioEmptyLauncher(
            onPickAudioFile = onPickAudioFile,
            onPickVideoAudioSource = onPickVideoAudioSource,
            onLaunchDemoAudio = onLaunchDemoAudio,
            modifier = modifier
        )
        return
    }

    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var bypassDsp by remember { mutableStateOf(false) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var totalDurationMs by remember { mutableLongStateOf(state.durationMs.coerceAtLeast(1L)) }

    val exoPlayer = remember(context) {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(ctx)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .setAudioProcessors(arrayOf(audioProcessor))
                    .build()
            }
        }
        ExoPlayer.Builder(context, renderersFactory).build().apply {
            repeatMode = Player.REPEAT_MODE_ALL
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && exoPlayer.duration > 0L) {
                    totalDurationMs = exoPlayer.duration
                }
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && exoPlayer.isPlaying) {
                exoPlayer.pause()
            }
        }
        exoPlayer.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            audioProcessor.enabled = true
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(state.sourceUri) {
        state.sourceUri?.let { uri ->
            exoPlayer.setMediaItem(MediaItem.fromUri(uri))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    LaunchedEffect(state.playbackSpeed) {
        exoPlayer.setPlaybackSpeed(state.playbackSpeed)
    }

    LaunchedEffect(bypassDsp) {
        audioProcessor.enabled = !bypassDsp
    }

    LaunchedEffect(isExporting) {
        if (isExporting && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }

    LaunchedEffect(exoPlayer, isPlaying, state.trimStartMs, state.trimEndMs) {
        while (true) {
            currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (exoPlayer.duration > 0L) {
                totalDurationMs = exoPlayer.duration
            }
            if (isPlaying && state.trimEndMs > state.trimStartMs && currentPosMs >= state.trimEndMs) {
                exoPlayer.seekTo(state.trimStartMs)
            }
            delay(120L)
        }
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.sourceName.ifBlank { "Proiect Audio Dolby Atmos" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val bitrateBadge = if (state.sourceBitrateKbps > 0) {
                            "${state.sourceBitrateKbps} kbps"
                        } else {
                            info?.audioCodec ?: "AUDIO"
                        }
                        TelemetryBadge(label = bitrateBadge, accentColor = HdrAmber)
                        TelemetryBadge(label = state.audioPreset.badge, accentColor = DolbyCyan)
                        if (state.noiseReductionStrength > 0.05f) {
                            TelemetryBadge(label = "NR ${(state.noiseReductionStrength * 100).toInt()}%", accentColor = EmeraldOk)
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onReset,
                        modifier = Modifier.testTag("audio_studio_reset_button")
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = stringResource(R.string.btn_reset))
                    }
                    Button(
                        onClick = onExport,
                        colors = ButtonDefaults.buttonColors(containerColor = DolbyCyan, contentColor = ObsidianBg),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .testTag("audio_studio_top_export_button")
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Exportă", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Live Audio Mastering Deck Visualizer + A/B Bypass
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StudioSurface,
                border = BorderStroke(1.dp, if (bypassDsp) StudioBorder else DolbyCyan.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TelemetryBadge(
                            label = if (bypassDsp) "ORIGINAL (FĂRĂ DSP)" else "DOLBY ATMOS + CLEAN ACTIV",
                            accentColor = if (bypassDsp) HdrAmber else EmeraldOk
                        )
                        SelectablePill(
                            label = if (bypassDsp) "Compară: Original" else "Compară cu Original",
                            selected = bypassDsp,
                            onClick = { bypassDsp = !bypassDsp },
                            accentColor = HdrAmber,
                            testTag = "audio_studio_ab_bypass"
                        )
                    }
                    SpatialSpectrumVisualizer(
                        spatialWidth = state.spatialWidth,
                        bassBoostDb = state.bassBoostDb,
                        clarityDb = state.clarityDb,
                        enabled = !bypassDsp
                    )
                }
            }

            // Player Transport & Seek Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = DolbyCyan,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(44.dp)
                        .testTag("audio_studio_play_pause"),
                    onClick = {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.cd_play_pause),
                            tint = ObsidianBg
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Slider(
                        value = currentPosMs.toFloat().coerceIn(0f, totalDurationMs.toFloat()),
                        onValueChange = { pos ->
                            currentPosMs = pos.toLong()
                            exoPlayer.seekTo(currentPosMs)
                        },
                        valueRange = 0f..totalDurationMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = DolbyCyan,
                            activeTrackColor = DolbyCyan,
                            inactiveTrackColor = StudioSurfaceHighest
                        ),
                        modifier = Modifier.testTag("audio_studio_seek_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatDurationMs(currentPosMs)} / ${formatDurationMs(totalDurationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        Spacer(Modifier.weight(1f))
                        val targetLabel = when {
                            state.exportFormat == AudioExportFormat.WAV_LOSSLESS || state.bitratePreset == AudioBitratePreset.LOSSLESS ->
                                "${state.sampleRatePreset.hz / 1000} kHz Lossless"
                            state.exportFormat == AudioExportFormat.MP3_ATMOS ->
                                "320 kbps · ${state.exportFormat.shortBadge}"
                            else ->
                                "${state.bitratePreset.bps / 1000} kbps · ${state.exportFormat.shortBadge}"
                        }
                        Text(
                            text = targetLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = HdrAmber,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                TextButton(
                    onClick = onPickAudioFile,
                    modifier = Modifier.testTag("audio_studio_switch_source")
                ) {
                    Text("Alt Audio")
                }
            }

            // Auto / Manual Conversion Banner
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
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val srcTxt = if (state.sourceBitrateKbps > 0) "${state.sourceBitrateKbps} kbps" else "Audio"
                        val dstTxt = when (state.exportFormat) {
                            AudioExportFormat.WAV_LOSSLESS -> "1536+ kbps"
                            AudioExportFormat.MP3_ATMOS -> "320 kbps MP3"
                            else -> "${state.bitratePreset.bps / 1000} kbps"
                        }
                        TelemetryBadge(
                            label = "$srcTxt → $dstTxt Atmos",
                            accentColor = EmeraldOk,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SelectablePill(
                                label = "Automat",
                                selected = state.upscaleMode == UpscaleMode.AUTO,
                                onClick = { onSetUpscaleMode(UpscaleMode.AUTO) },
                                accentColor = DolbyCyan,
                                testTag = "audio_mode_auto_pill"
                            )
                            SelectablePill(
                                label = "Manual",
                                selected = state.upscaleMode == UpscaleMode.MANUAL,
                                onClick = { onSetUpscaleMode(UpscaleMode.MANUAL) },
                                accentColor = HdrAmber,
                                testTag = "audio_mode_manual_pill"
                            )
                        }
                    }
                    if (state.autoSummary.isNotBlank()) {
                        Text(
                            text = if (state.upscaleMode == UpscaleMode.AUTO) {
                                state.autoSummary
                            } else {
                                "Mod Manual: ajustează eliminarea zgomotului, Atmos 3D, EQ 4 benzi și formatul de export."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val tabs = listOf("Dolby Atmos", "Fără Zgomot", "EQ & Trim", "Export 320+")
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
                        modifier = Modifier.testTag("audio_studio_tab_$index")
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
                    0 -> AudioAtmosSpatialPanel(state, onUpdateState, onApplyPreset)
                    1 -> AudioNoiseAndRestorePanel(state, onUpdateState)
                    2 -> AudioEqAndTrimPanel(state, totalDurationMs, onUpdateState)
                    else -> AudioExportConfigPanel(state, onUpdateState, onExport)
                }
            }
        }
    }
}

@Composable
private fun AudioEmptyLauncher(
    onPickAudioFile: () -> Unit,
    onPickVideoAudioSource: () -> Unit,
    onLaunchDemoAudio: () -> Unit,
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
                        Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = DolbyCyan,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.audio_empty_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = stringResource(R.string.audio_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onPickAudioFile,
                    colors = ButtonDefaults.buttonColors(containerColor = DolbyCyan, contentColor = ObsidianBg),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("audio_empty_pick_file")
                ) {
                    Icon(Icons.Rounded.AudioFile, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Alege Audio (MP3, AAC, WAV, FLAC, OGG)", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onPickVideoAudioSource,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("audio_empty_extract_video")
                ) {
                    Icon(Icons.Rounded.MovieCreation, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Extrage & Masterizează Audio din Video")
                }
                TextButton(
                    onClick = onLaunchDemoAudio,
                    modifier = Modifier.testTag("audio_empty_demo_button")
                ) {
                    Icon(Icons.Rounded.PlayCircleOutline, contentDescription = null, tint = HdrAmber)
                    Spacer(Modifier.width(6.dp))
                    Text("Test Live: 123 kbps + Zgomot → Atmos 320+ kbps", color = HdrAmber)
                }
            }
        }
    }
}
