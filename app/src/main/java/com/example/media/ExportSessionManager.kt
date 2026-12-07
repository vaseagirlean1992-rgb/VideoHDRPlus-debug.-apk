package com.example.media

import android.annotation.SuppressLint
import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.example.data.StudioHistoryStore
import com.example.model.AudioEditState
import com.example.model.ExportUiState
import com.example.model.MediaKind
import com.example.model.PhotoEditState
import com.example.model.RecentProjectRecord
import com.example.model.VideoEditState
import com.example.ui.components.formatFileSize
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Application-scoped coordinator that runs video, photo, and audio exports independently of
 * Activity/ViewModel lifecycles and pairs with [ExportForegroundService] so encoding continues
 * reliably when the app is backgrounded or the screen turns off.
 */
@UnstableApi
@SuppressLint("StaticFieldLeak")
object ExportSessionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _exportState = MutableStateFlow<ExportUiState>(ExportUiState.Idle)
    val exportState: StateFlow<ExportUiState> = _exportState.asStateFlow()

    private var appContext: Context? = null
    private var historyStore: StudioHistoryStore? = null
    private var videoExportEngine: VideoExportEngine? = null
    private var audioExportEngine: AudioExportEngine? = null
    private var activeJob: Job? = null

    private fun ensureInitialized(context: Context): Context {
        val ctx = appContext ?: context.applicationContext.also { app ->
            appContext = app
            historyStore = StudioHistoryStore(app)
            videoExportEngine = VideoExportEngine(app)
            audioExportEngine = AudioExportEngine(app)
        }
        return ctx
    }

    fun startVideoExport(context: Context, state: VideoEditState) {
        if (state.sourceUri == null) return
        val ctx = ensureInitialized(context)
        val engine = videoExportEngine ?: return
        val store = historyStore ?: return

        cancelEnginesOnly()
        activeJob?.cancel()

        _exportState.value = ExportUiState.Processing(
            progressPercent = 0,
            stageLabel = "Pregătire export ${state.resolutionPreset.label}...",
            etaLabel = ""
        )
        ExportForegroundService.start(ctx)

        activeJob = scope.launch {
            try {
                val result = engine.exportVideo(state) { pct, stage, eta ->
                    if (isActive && _exportState.value is ExportUiState.Processing) {
                        _exportState.value = ExportUiState.Processing(pct, stage, eta)
                    }
                }
                if (!isActive || _exportState.value is ExportUiState.Idle) return@launch

                result.onSuccess { output ->
                    val sizeLabel = if (output.fileSizeBytes > 0L) " · ${formatFileSize(output.fileSizeBytes)}" else ""
                    val resLabel = if (output.actualWidth > 0 && output.actualHeight > 0) {
                        "${output.actualWidth}×${output.actualHeight}p"
                    } else {
                        state.resolutionPreset.label
                    }
                    val hdrLabel = if (output.isHdr10Bit) "10-bit HDR" else if (state.hdrPopGain > 0.1f) "HDR+" else "SDR"
                    val summary = "$resLabel · ${output.actualCodecTag} $hdrLabel$sizeLabel · ${state.audioPreset.badge}"
                    _exportState.value = ExportUiState.Success(
                        outputUri = output.uri,
                        fileName = output.fileName,
                        summary = summary,
                        isVideo = true,
                        detailNote = output.resolutionNote
                    )
                    store.addRecentProject(
                        RecentProjectRecord(
                            id = UUID.randomUUID().toString(),
                            title = output.fileName,
                            uriString = output.uri.toString(),
                            kind = MediaKind.VIDEO.name,
                            badge = "${output.actualCodecTag} $hdrLabel · ${state.audioPreset.badge}",
                            resolutionLabel = "$resLabel$sizeLabel",
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }.onFailure { err ->
                    if (!isActive || err is CancellationException || _exportState.value is ExportUiState.Idle) {
                        return@onFailure
                    }
                    _exportState.value = ExportUiState.Error(
                        err.localizedMessage ?: "Exportul video a eșuat."
                    )
                }
            } catch (_: CancellationException) {
                // Ignored when cancelled explicitly
            }
        }
    }

    fun startAudioExport(context: Context, state: AudioEditState) {
        if (state.sourceUri == null) return
        val ctx = ensureInitialized(context)
        val engine = audioExportEngine ?: return
        val store = historyStore ?: return

        cancelEnginesOnly()
        activeJob?.cancel()

        _exportState.value = ExportUiState.Processing(
            progressPercent = 0,
            stageLabel = "Pregătire masterizare Dolby Atmos...",
            etaLabel = ""
        )
        ExportForegroundService.start(ctx)

        activeJob = scope.launch {
            try {
                val result = engine.exportAudio(state) { pct, stage, eta ->
                    if (isActive && _exportState.value is ExportUiState.Processing) {
                        _exportState.value = ExportUiState.Processing(pct, stage, eta)
                    }
                }
                if (!isActive || _exportState.value is ExportUiState.Idle) return@launch

                result.onSuccess { output ->
                    val sizeLabel = if (output.fileSizeBytes > 0L) " · ${formatFileSize(output.fileSizeBytes)}" else ""
                    val summary = "${output.actualFormat.shortBadge} · ${output.actualBitrateKbps} kbps · ${output.actualSampleRateHz / 1000} kHz · ${state.audioPreset.badge}$sizeLabel"
                    _exportState.value = ExportUiState.Success(
                        outputUri = output.uri,
                        fileName = output.fileName,
                        summary = summary,
                        isVideo = false,
                        isAudio = true
                    )
                    store.addRecentProject(
                        RecentProjectRecord(
                            id = UUID.randomUUID().toString(),
                            title = output.fileName,
                            uriString = output.uri.toString(),
                            kind = MediaKind.AUDIO.name,
                            badge = "${output.actualBitrateKbps} kbps · ${state.audioPreset.badge}",
                            resolutionLabel = "${output.actualFormat.shortBadge}$sizeLabel",
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }.onFailure { err ->
                    if (!isActive || err is CancellationException || _exportState.value is ExportUiState.Idle) {
                        return@onFailure
                    }
                    _exportState.value = ExportUiState.Error(
                        err.localizedMessage ?: "Exportul audio a eșuat."
                    )
                }
            } catch (_: CancellationException) {
                // Ignored when cancelled explicitly
            }
        }
    }

    fun startPhotoExport(context: Context, state: PhotoEditState) {
        if (state.sourceUri == null) return
        val ctx = ensureInitialized(context)
        val store = historyStore ?: return

        cancelEnginesOnly()
        activeJob?.cancel()

        _exportState.value = ExportUiState.Processing(
            progressPercent = 5,
            stageLabel = "Pregătire randare foto HDR..."
        )
        ExportForegroundService.start(ctx)

        activeJob = scope.launch {
            try {
                val result = PhotoProcessor.exportPhotoToGallery(ctx, state) { pct, stage ->
                    if (isActive && _exportState.value is ExportUiState.Processing) {
                        _exportState.value = ExportUiState.Processing(pct, stage)
                    }
                }
                if (!isActive || _exportState.value is ExportUiState.Idle) return@launch

                result.onSuccess { (uri, name) ->
                    val summary = "${state.resolutionPreset.label} · ${state.exportFormat.label}"
                    _exportState.value = ExportUiState.Success(
                        outputUri = uri,
                        fileName = name,
                        summary = summary,
                        isVideo = false
                    )
                    store.addRecentProject(
                        RecentProjectRecord(
                            id = UUID.randomUUID().toString(),
                            title = name,
                            uriString = uri.toString(),
                            kind = MediaKind.PHOTO.name,
                            badge = state.exportFormat.extension.uppercase(),
                            resolutionLabel = state.resolutionPreset.label,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }.onFailure { err ->
                    if (!isActive || err is CancellationException || _exportState.value is ExportUiState.Idle) {
                        return@onFailure
                    }
                    _exportState.value = ExportUiState.Error(
                        err.localizedMessage ?: "Salvarea fotografiei a eșuat."
                    )
                }
            } catch (_: CancellationException) {
                // Ignored when cancelled explicitly
            }
        }
    }

    fun cancelExport(context: Context) {
        ensureInitialized(context)
        activeJob?.cancel()
        activeJob = null
        cancelEnginesOnly()
        _exportState.value = ExportUiState.Idle
        ExportForegroundService.stop(context)
    }

    fun dismissDialog() {
        if (_exportState.value !is ExportUiState.Processing) {
            _exportState.value = ExportUiState.Idle
        }
    }

    fun reportError(message: String) {
        if (_exportState.value !is ExportUiState.Processing) {
            _exportState.value = ExportUiState.Error(message)
        }
    }

    private fun cancelEnginesOnly() {
        videoExportEngine?.cancelActiveExport()
        audioExportEngine?.cancelActiveExport()
    }
}
