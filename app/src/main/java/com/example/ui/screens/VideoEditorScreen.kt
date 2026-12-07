package com.example.ui.screens

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FolderOpen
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
import androidx.compose.ui.viewinterop.AndroidView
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.media.SpatialMasteringAudioProcessor
import com.example.media.VideoEffectsFactory
import com.example.media.VideoSizeOptimizer
import com.example.model.AudioSpatialPreset
import com.example.model.ColorLutPreset
import com.example.model.DeviceCapabilities
import com.example.model.FileSizeTargetPreset
import com.example.model.InspectedMediaInfo
import com.example.model.UpscaleMode
import com.example.model.VideoEditState
import com.example.ui.components.SelectablePill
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
import com.example.ui.theme.StudioSurfaceHighest
import kotlinx.coroutines.delay

@UnstableApi
@Composable
fun VideoEditorScreen(
    state: VideoEditState,
    info: InspectedMediaInfo?,
    capabilities: DeviceCapabilities = DeviceCapabilities(),
    audioProcessor: SpatialMasteringAudioProcessor,
    isExporting: Boolean,
    onPickVideoGallery: () -> Unit,
    onPickAnyVideoFormat: () -> Unit,
    onPickAudioTrack: () -> Unit,
    onClearAudioTrack: () -> Unit,
    onLaunchDemoVideo: () -> Unit,
    onLaunchDemo480pVideo: () -> Unit,
    onSetUpscaleMode: (UpscaleMode) -> Unit,
    onUpdateState: ((VideoEditState) -> VideoEditState) -> Unit,
    onApplyLut: (ColorLutPreset) -> Unit,
    onApplyAudioPreset: (AudioSpatialPreset) -> Unit,
    onReset: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.sourceUri == null) {
        VideoEmptyLauncher(
            onPickVideoGallery = onPickVideoGallery,
            onPickAnyVideoFormat = onPickAnyVideoFormat,
            onLaunchDemoVideo = onLaunchDemoVideo,
            onLaunchDemo480pVideo = onLaunchDemo480pVideo,
            modifier = modifier
        )
        return
    }

    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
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

    LaunchedEffect(
        state.brightness,
        state.contrast,
        state.saturation,
        state.hue,
        state.hdrPopGain,
        state.detailSharpness,
        state.denoiseDeblock,
        state.lutPreset,
        state.rotationDegrees,
        state.aspectPreset
    ) {
        val previewEffects = VideoEffectsFactory.buildVideoEffects(
            state = state,
            includeOutputResolution = false
        )
        exoPlayer.setVideoEffects(previewEffects)
    }

    LaunchedEffect(state.playbackSpeed) {
        exoPlayer.setPlaybackSpeed(state.playbackSpeed)
    }

    LaunchedEffect(state.muteOriginalAudio) {
        exoPlayer.volume = if (state.muteOriginalAudio) 0f else 1f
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
            delay(150L)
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
                        text = state.sourceName.ifBlank { "Proiect Video" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TelemetryBadge(
                            label = info?.hdrProfile?.label ?: "HDR10+",
                            accentColor = HdrAmber
                        )
                        TelemetryBadge(
                            label = state.audioPreset.badge,
                            accentColor = DolbyCyan
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onReset,
                        modifier = Modifier.testTag("video_reset_button")
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = stringResource(R.string.btn_reset))
                    }
                    Button(
                        onClick = onExport,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HdrAmber,
                            contentColor = ObsidianBg
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .testTag("video_top_export_button")
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Exportă", fontWeight = FontWeight.Bold)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(ObsidianBg),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = HdrAmber,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(44.dp)
                        .testTag("video_play_pause_button"),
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
                            thumbColor = HdrAmber,
                            activeTrackColor = HdrAmber,
                            inactiveTrackColor = StudioSurfaceHighest
                        ),
                        modifier = Modifier.testTag("video_seek_slider")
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
                        Text(
                            text = "${state.playbackSpeed}x · ${state.resolutionPreset.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = DolbyCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                TextButton(
                    onClick = onPickVideoGallery,
                    modifier = Modifier.testTag("video_switch_source_button")
                ) {
                    Text("Alt Clip")
                }
            }

            // Upscale Auto / Manual Control Banner
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioSurfaceHigh,
                border = BorderStroke(
                    1.dp,
                    if (state.upscaleMode == UpscaleMode.AUTO) HdrAmber.copy(alpha = 0.6f) else DolbyCyan.copy(alpha = 0.6f)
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
                        val srcRes = if (state.sourceWidth > 0 && state.sourceHeight > 0) {
                            "${state.sourceWidth}×${state.sourceHeight}p"
                        } else {
                            "Sursă SD/HD"
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TelemetryBadge(
                                label = "$srcRes → ${state.resolutionPreset.label}",
                                accentColor = EmeraldOk
                            )
                            if (state.fileSizeTargetPreset != FileSizeTargetPreset.UNLIMITED || state.sourceFileSizeBytes > 0L) {
                                val srcSize = if (state.sourceFileSizeBytes > 0L) {
                                    formatFileSize(state.sourceFileSizeBytes)
                                } else {
                                    "Video"
                                }
                                val estBytes = VideoSizeOptimizer.estimateOutputSizeBytes(state)
                                val sizeBadge = if (state.fileSizeTargetPreset != FileSizeTargetPreset.UNLIMITED) {
                                    "$srcSize → ~${formatFileSize(estBytes)} (${state.fileSizeTargetPreset.shortBadge})"
                                } else {
                                    "$srcSize → ~${formatFileSize(estBytes)} (${state.targetBitrateMbps} Mbps)"
                                }
                                TelemetryBadge(
                                    label = sizeBadge,
                                    accentColor = DolbyCyan
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SelectablePill(
                                label = "Automat",
                                selected = state.upscaleMode == UpscaleMode.AUTO,
                                onClick = { onSetUpscaleMode(UpscaleMode.AUTO) },
                                accentColor = HdrAmber,
                                testTag = "video_mode_auto_pill"
                            )
                            SelectablePill(
                                label = "Manual",
                                selected = state.upscaleMode == UpscaleMode.MANUAL,
                                onClick = { onSetUpscaleMode(UpscaleMode.MANUAL) },
                                accentColor = DolbyCyan,
                                testTag = "video_mode_manual_pill"
                            )
                        }
                    }
                    if (state.autoUpscaleSummary.isNotBlank()) {
                        Text(
                            text = if (state.upscaleMode == UpscaleMode.AUTO) {
                                state.autoUpscaleSummary
                            } else {
                                "Mod Manual activ: ajustează claritatea GPU (${(state.detailSharpness * 100).toInt()}%), deblock, LUT și rezoluția."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val maxTier = if (capabilities.supports4kHevcEncode || capabilities.maxHardwareVideoWidth >= 3840) "4K" else "2K"
            val tabs = listOf("Culoare & HDR", "Cadru & Trim", "Dolby Atmos", "Export $maxTier")
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = StudioSurface,
                contentColor = HdrAmber,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                        color = HdrAmber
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
                        modifier = Modifier.testTag("video_tab_$index")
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
                    0 -> VideoColorGradingPanel(state, onUpdateState, onApplyLut)
                    1 -> VideoTrimAndGeometryPanel(state, totalDurationMs, onUpdateState)
                    2 -> DolbyAtmosAudioPanel(
                        state = state,
                        onUpdateState = onUpdateState,
                        onApplyPreset = onApplyAudioPreset,
                        onPickAudioTrack = onPickAudioTrack,
                        onClearAudioTrack = onClearAudioTrack
                    )
                    else -> VideoExportConfigPanel(state, capabilities, onUpdateState, onSetUpscaleMode, onExport)
                }
            }
        }
    }
}

@Composable
private fun VideoEmptyLauncher(
    onPickVideoGallery: () -> Unit,
    onPickAnyVideoFormat: () -> Unit,
    onLaunchDemoVideo: () -> Unit,
    onLaunchDemo480pVideo: () -> Unit,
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
                        .background(HdrAmber.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.MovieCreation,
                        contentDescription = null,
                        tint = HdrAmber,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.video_empty_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = stringResource(R.string.video_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onPickVideoGallery,
                    colors = ButtonDefaults.buttonColors(containerColor = HdrAmber, contentColor = ObsidianBg),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("video_empty_pick_gallery")
                ) {
                    Icon(Icons.Rounded.MovieCreation, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_pick_video_gallery), fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onPickAnyVideoFormat,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("video_empty_pick_any")
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_pick_any_video))
                }
                TextButton(
                    onClick = onLaunchDemo480pVideo,
                    modifier = Modifier.testTag("video_empty_demo_480p_button")
                ) {
                    Icon(Icons.Rounded.PlayCircleOutline, contentDescription = null, tint = HdrAmber)
                    Spacer(Modifier.width(6.dp))
                    Text("Test Automat: 480p → 3840×2160p", color = HdrAmber)
                }
                TextButton(
                    onClick = onLaunchDemoVideo,
                    modifier = Modifier.testTag("video_empty_demo_button")
                ) {
                    Icon(Icons.Rounded.PlayCircleOutline, contentDescription = null, tint = DolbyCyan)
                    Spacer(Modifier.width(6.dp))
                    Text("Generează & Editează Clip Demo 4K", color = DolbyCyan)
                }
            }
        }
    }
}
