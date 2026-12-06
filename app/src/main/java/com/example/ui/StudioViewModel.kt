package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.example.data.StudioHistoryStore
import com.example.media.AudioExportEngine
import com.example.media.MediaInspector
import com.example.media.PhotoProcessor
import com.example.media.SpatialMasteringAudioProcessor
import com.example.media.VideoEffectsFactory
import com.example.media.VideoExportEngine
import com.example.media.VideoSizeOptimizer
import com.example.model.AudioBitratePreset
import com.example.model.AudioEditState
import com.example.model.AudioExportFormat
import com.example.model.AudioSampleRatePreset
import com.example.model.AudioSpatialPreset
import com.example.model.ColorLutPreset
import com.example.model.ColorizeStyle
import com.example.model.DeviceCapabilities
import com.example.model.ExportUiState
import com.example.model.FileSizeTargetPreset
import com.example.model.HdrExportMode
import com.example.model.HealSpot
import com.example.model.InspectedMediaInfo
import com.example.model.MediaKind
import com.example.model.PhotoEditState
import com.example.model.PhotoExportFormat
import com.example.model.PhotoResolutionPreset
import com.example.model.RecentProjectRecord
import com.example.model.UpscaleMode
import com.example.model.VideoAspectPreset
import com.example.model.VideoCodecPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
import com.example.ui.components.formatFileSize
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@UnstableApi
class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val historyStore = StudioHistoryStore(appContext)
    private val exportEngine = VideoExportEngine(appContext)
    private val audioExportEngine = AudioExportEngine(appContext)

    val liveAudioProcessor = SpatialMasteringAudioProcessor()
    val liveStudioAudioProcessor = SpatialMasteringAudioProcessor()

    val recentProjects: StateFlow<List<RecentProjectRecord>> = historyStore.recentProjects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _deviceCapabilities = MutableStateFlow(DeviceCapabilities())
    val deviceCapabilities: StateFlow<DeviceCapabilities> = _deviceCapabilities.asStateFlow()

    private val _videoState = MutableStateFlow(VideoEditState())
    val videoState: StateFlow<VideoEditState> = _videoState.asStateFlow()

    private val _videoInfo = MutableStateFlow<InspectedMediaInfo?>(null)
    val videoInfo: StateFlow<InspectedMediaInfo?> = _videoInfo.asStateFlow()

    private val _photoState = MutableStateFlow(PhotoEditState())
    val photoState: StateFlow<PhotoEditState> = _photoState.asStateFlow()

    private val _photoInfo = MutableStateFlow<InspectedMediaInfo?>(null)
    val photoInfo: StateFlow<InspectedMediaInfo?> = _photoInfo.asStateFlow()

    private val _audioState = MutableStateFlow(AudioEditState())
    val audioState: StateFlow<AudioEditState> = _audioState.asStateFlow()

    private val _audioInfo = MutableStateFlow<InspectedMediaInfo?>(null)
    val audioInfo: StateFlow<InspectedMediaInfo?> = _audioInfo.asStateFlow()

    private val _photoSourceBitmap = MutableStateFlow<Bitmap?>(null)
    val photoSourceBitmap: StateFlow<Bitmap?> = _photoSourceBitmap.asStateFlow()

    private val _photoPreviewBitmap = MutableStateFlow<Bitmap?>(null)
    val photoPreviewBitmap: StateFlow<Bitmap?> = _photoPreviewBitmap.asStateFlow()

    private val _photoHasGainmap = MutableStateFlow(false)
    val photoHasGainmap: StateFlow<Boolean> = _photoHasGainmap.asStateFlow()

    private var photoRenderJob: Job? = null
    private var activeExportJob: Job? = null

    private val _inspectedInfo = MutableStateFlow<InspectedMediaInfo?>(null)
    val inspectedInfo: StateFlow<InspectedMediaInfo?> = _inspectedInfo.asStateFlow()

    private val _exportState = MutableStateFlow<ExportUiState>(ExportUiState.Idle)
    val exportState: StateFlow<ExportUiState> = _exportState.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private var capabilitiesLoaded = false

    init {
        viewModelScope.launch {
            ensureCapabilities()
        }
        VideoEffectsFactory.configureAudioProcessor(liveAudioProcessor, _videoState.value)
        VideoEffectsFactory.configureAudioProcessor(liveStudioAudioProcessor, _audioState.value)
    }

    private suspend fun ensureCapabilities(): DeviceCapabilities {
        if (!capabilitiesLoaded) {
            val caps = MediaInspector.queryDeviceCapabilities(appContext)
            _deviceCapabilities.value = caps
            capabilitiesLoaded = true
        }
        return _deviceCapabilities.value
    }

    private var pendingForceUnder2Gb = false

    fun armCompressUnder2GbOnNextPick() {
        pendingForceUnder2Gb = true
    }

    fun loadVideo(uri: Uri) {
        val forceUnder2Gb = pendingForceUnder2Gb
        pendingForceUnder2Gb = false
        viewModelScope.launch {
            _isBusy.value = true
            val caps = ensureCapabilities()
            val info = MediaInspector.inspectUri(appContext, uri)
            _videoInfo.value = info
            val autoState = buildAutoUpscaledVideoState(
                info = info,
                capabilities = caps,
                forceUnder2Gb = forceUnder2Gb
            )
            _videoState.value = autoState
            VideoEffectsFactory.configureAudioProcessor(liveAudioProcessor, autoState)
            _isBusy.value = false
        }
    }

    private fun buildAutoUpscaledVideoState(
        info: InspectedMediaInfo,
        capabilities: DeviceCapabilities = _deviceCapabilities.value,
        forceUnder2Gb: Boolean = false
    ): VideoEditState {
        val minDim = minOf(info.width, info.height).takeIf { it > 0 } ?: 480
        val isLowRes = minDim <= 540
        val isMediumHd = minDim in 541..1080
        val isLarge4Gb = VideoSizeOptimizer.isLarge4GbPlus(info.fileSizeBytes) || forceUnder2Gb

        val sharpness = when {
            isLowRes -> 0.72f
            isMediumHd -> 0.45f
            else -> 0.28f
        }
        val denoise = when {
            isLowRes -> 0.42f
            isMediumHd -> 0.18f
            else -> 0.10f
        }
        val hdrPop = if (isLowRes) 0.45f else 0.35f
        val contrast = 0f
        val saturation = 0f
        val targetResolution = when {
            capabilities.supports4kHevcEncode || capabilities.maxHardwareVideoWidth >= 3840 ->
                VideoResolutionPreset.UHD_4K
            capabilities.maxHardwareVideoWidth >= 2560 ->
                VideoResolutionPreset.QHD_2K
            else -> VideoResolutionPreset.FHD_1080
        }
        val bitrate = VideoSizeOptimizer.computeSmartTargetBitrateMbps(
            sourceFileSizeBytes = info.fileSizeBytes,
            durationMs = info.durationMs,
            sourceWidth = info.width,
            sourceHeight = info.height,
            frameRate = info.frameRate,
            sourceVideoCodec = info.videoCodec,
            resolutionPreset = targetResolution,
            codecPreset = VideoCodecPreset.HEVC_H265
        )
        val isLongMovie = info.durationMs >= 600_000L
        val targetPreset = if (isLarge4Gb) FileSizeTargetPreset.UNDER_2GB else FileSizeTargetPreset.UNLIMITED

        val baseState = VideoEditState(
            sourceUri = info.uri,
            sourceName = info.displayName,
            sourceWidth = info.width,
            sourceHeight = info.height,
            sourceFileSizeBytes = info.fileSizeBytes,
            upscaleMode = UpscaleMode.AUTO,
            detailSharpness = sharpness,
            denoiseDeblock = denoise,
            targetBitrateMbps = bitrate,
            fastTurboExport = isLongMovie,
            fileSizeTargetPreset = targetPreset,
            customMaxSizeMb = 1920,
            highEfficiencyVbr = true,
            durationMs = info.durationMs,
            trimStartMs = 0L,
            trimEndMs = info.durationMs,
            contrast = contrast,
            saturation = saturation,
            hdrPopGain = hdrPop,
            lutPreset = ColorLutPreset.NATURAL,
            resolutionPreset = targetResolution,
            codecPreset = VideoCodecPreset.HEVC_H265,
            hdrExportMode = HdrExportMode.KEEP_HDR
        )

        val resLabel = if (info.width > 0 && info.height > 0) "${info.width}×${info.height}p" else "SD"
        val estSize = formatFileSize(VideoSizeOptimizer.estimateOutputSizeBytes(baseState))
        val targetTag = when (targetResolution) {
            VideoResolutionPreset.UHD_4K -> "3840×2160p"
            VideoResolutionPreset.QHD_2K -> "2560×1440p"
            VideoResolutionPreset.FHD_1080 -> "1920×1080p"
            else -> targetResolution.label
        }
        val targetShortName = when (targetResolution) {
            VideoResolutionPreset.UHD_4K -> "4K UHD"
            VideoResolutionPreset.QHD_2K -> "2K QHD"
            VideoResolutionPreset.FHD_1080 -> "Full HD"
            else -> targetResolution.label
        }
        val summary = if (isLarge4Gb) {
            val srcSize = if (info.fileSizeBytes > 0L) formatFileSize(info.fileSizeBytes) else "4+ GB"
            val qScore = VideoSizeOptimizer.computePerceptualQualityScore(baseState)
            "Automat ($srcSize → ~$estSize): $targetShortName HEVC VBR · Calitate vizuală ~$qScore% · Atmos"
        } else if (targetResolution != VideoResolutionPreset.UHD_4K) {
            "Automat (Limită telefon $targetShortName): $resLabel → ${targetTag} HEVC · Smart ${bitrate} Mbps (~$estSize) · Atmos"
        } else {
            "Automat: $resLabel → ${targetTag} HEVC · Smart ${bitrate} Mbps (~$estSize) · Atmos"
        }

        return baseState.copy(autoUpscaleSummary = summary)
    }

    fun setVideoUpscaleMode(mode: UpscaleMode) {
        val info = _videoInfo.value
        if (mode == UpscaleMode.AUTO && info != null) {
            val current = _videoState.value
            val keepUnder2Gb = current.fileSizeTargetPreset == FileSizeTargetPreset.UNDER_2GB
            val auto = buildAutoUpscaledVideoState(
                info = info,
                capabilities = _deviceCapabilities.value,
                forceUnder2Gb = keepUnder2Gb
            ).copy(
                trimStartMs = current.trimStartMs,
                trimEndMs = current.trimEndMs,
                audioOverlayUri = current.audioOverlayUri,
                audioOverlayName = current.audioOverlayName,
                muteOriginalAudio = current.muteOriginalAudio,
                audioPreset = current.audioPreset,
                spatialWidth = current.spatialWidth,
                bassBoostDb = current.bassBoostDb,
                clarityDb = current.clarityDb,
                masterGainDb = current.masterGainDb
            )
            _videoState.value = auto
            VideoEffectsFactory.configureAudioProcessor(liveAudioProcessor, auto)
        } else {
            updateVideoState { it.copy(upscaleMode = mode) }
        }
    }

    fun loadAudioTrackForVideo(uri: Uri) {
        viewModelScope.launch {
            val info = MediaInspector.inspectUri(appContext, uri)
            _videoState.update {
                it.copy(
                    audioOverlayUri = uri,
                    audioOverlayName = info.displayName
                )
            }
        }
    }

    fun clearAudioTrackOverlay() {
        _videoState.update { it.copy(audioOverlayUri = null, audioOverlayName = null) }
    }

    private var pendingAutoFaceCleanOnNextPhoto = false
    private var pendingAutoRestoreBwOnNextPhoto = false

    fun armFaceCleanOnNextPhoto() {
        pendingAutoFaceCleanOnNextPhoto = true
    }

    fun armRestoreBwOnNextPhoto() {
        pendingAutoRestoreBwOnNextPhoto = true
    }

    fun loadPhoto(uri: Uri) {
        val forceFaceClean = pendingAutoFaceCleanOnNextPhoto
        val forceRestoreBw = pendingAutoRestoreBwOnNextPhoto
        pendingAutoFaceCleanOnNextPhoto = false
        pendingAutoRestoreBwOnNextPhoto = false

        viewModelScope.launch {
            _isBusy.value = true
            val info = MediaInspector.inspectUri(appContext, uri)
            _photoInfo.value = info
            val preview = PhotoProcessor.loadPreviewBitmap(appContext, uri)
            val sourceBmp = preview?.first
            val isMono = sourceBmp?.let { PhotoProcessor.detectMonochromeBitmap(it) } ?: false

            _photoSourceBitmap.value = sourceBmp
            _photoPreviewBitmap.value = sourceBmp
            _photoHasGainmap.value = preview?.second ?: info.hasUltraHdrGainmap
            val initialState = buildAutoUpscaledPhotoState(
                info = info,
                isMonochrome = isMono,
                forceFaceClean = forceFaceClean,
                forceRestoreBw = forceRestoreBw
            )
            _photoState.value = initialState
            schedulePhotoPixelPreviewRender(initialState, immediate = true)
            _isBusy.value = false
        }
    }

    private fun buildAutoUpscaledPhotoState(
        info: InspectedMediaInfo,
        isMonochrome: Boolean = false,
        forceFaceClean: Boolean = false,
        forceRestoreBw: Boolean = false
    ): PhotoEditState {
        val maxEdge = maxOf(info.width, info.height)
        val isLowRes = maxEdge in 1..1280
        val sharpness = if (isLowRes || isMonochrome || forceRestoreBw) 0.45f else 0.25f
        val hdrBoost = 0.05f
        val enableBwRestore = isMonochrome || forceRestoreBw
        val restoreStrength = if (enableBwRestore) 0.65f else if (isLowRes) 0.25f else 0f
        val colorizeStrength = if (enableBwRestore) 0.85f else 0f
        val skinClean = if (forceFaceClean) 0.85f else 0f
        val skinSmooth = if (forceFaceClean) 0.22f else 0f
        val resLabel = if (info.width > 0) "${info.width}×${info.height}px" else "Standard"

        val summary = when {
            enableBwRestore -> "Automat (Alb-Negru/Veche): Colorizare ${(colorizeStrength * 100).toInt()}% · Restaurare 4K"
            forceFaceClean -> "Automat (Curățare Ten): Eliminare puncte & retuș 4K activ"
            else -> "Automat: $resLabel → 4K UHD (3840px) · Culori Naturale"
        }

        return PhotoEditState(
            sourceUri = info.uri,
            sourceName = info.displayName,
            sourceWidth = info.width,
            sourceHeight = info.height,
            isMonochromeSource = isMonochrome,
            upscaleMode = UpscaleMode.AUTO,
            autoUpscaleSummary = summary,
            skinCleanStrength = skinClean,
            skinSmoothStrength = skinSmooth,
            spotHealMode = forceFaceClean,
            oldPhotoRestoreStrength = restoreStrength,
            colorizeStrength = colorizeStrength,
            colorizeStyle = ColorizeStyle.NATURAL_PORTRAIT,
            contrast = 1.0f,
            saturation = 1.0f,
            hdrGainBoost = hdrBoost,
            sharpness = sharpness,
            lutPreset = ColorLutPreset.NATURAL,
            exportFormat = if (info.hasUltraHdrGainmap) {
                PhotoExportFormat.ULTRA_HDR_JPEG
            } else {
                PhotoExportFormat.JPEG
            },
            resolutionPreset = PhotoResolutionPreset.UHD_4K_3840
        )
    }

    fun setPhotoUpscaleMode(mode: UpscaleMode) {
        val info = _photoInfo.value
        if (mode == UpscaleMode.AUTO && info != null) {
            val current = _photoState.value
            val auto = buildAutoUpscaledPhotoState(
                info = info,
                isMonochrome = current.isMonochromeSource
            )
            _photoState.value = auto
            schedulePhotoPixelPreviewRender(auto, immediate = true)
        } else {
            _photoState.update { it.copy(upscaleMode = mode) }
        }
    }

    fun inspectAnyMedia(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            _inspectedInfo.value = MediaInspector.inspectUri(appContext, uri)
            _isBusy.value = false
        }
    }

    fun launchDemoPhoto(onReady: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val uri = PhotoProcessor.createDemoPhotoUri(appContext)
            loadPhoto(uri)
            _isBusy.value = false
            onReady()
        }
    }

    fun launchDemoVideo(onReady: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = exportEngine.generateDemoVideoClip()
            _isBusy.value = false
            result.onSuccess { uri ->
                loadVideo(uri)
                onReady()
            }.onFailure { err ->
                _exportState.value = ExportUiState.Error(
                    err.localizedMessage ?: "Nu s-a putut genera clipul demo."
                )
            }
        }
    }

    fun launchDemo480pTo4k(onReady: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = exportEngine.generateDemo480pVideoClip()
            _isBusy.value = false
            result.onSuccess { uri ->
                loadVideo(uri)
                onReady()
            }.onFailure { err ->
                _exportState.value = ExportUiState.Error(
                    err.localizedMessage ?: "Nu s-a putut genera clipul 480p."
                )
            }
        }
    }

    fun updateVideoState(transform: (VideoEditState) -> VideoEditState) {
        _videoState.update { current ->
            val updated = transform(current)
            VideoEffectsFactory.configureAudioProcessor(liveAudioProcessor, updated)
            updated
        }
    }

    fun applyVideoLut(lut: ColorLutPreset) {
        updateVideoState { it.copy(lutPreset = lut) }
    }

    fun applyAudioPreset(preset: AudioSpatialPreset) {
        updateVideoState {
            it.copy(
                audioPreset = preset,
                spatialWidth = preset.spatialWidth,
                bassBoostDb = preset.bassBoostDb,
                clarityDb = preset.clarityDb,
                masterGainDb = preset.masterGainDb
            )
        }
    }

    fun resetVideoEdits() {
        val info = _videoInfo.value
        if (info != null) {
            val auto = buildAutoUpscaledVideoState(info, capabilities = _deviceCapabilities.value)
            _videoState.value = auto
            VideoEffectsFactory.configureAudioProcessor(liveAudioProcessor, auto)
        } else {
            val current = _videoState.value
            updateVideoState {
                VideoEditState(
                    sourceUri = current.sourceUri,
                    sourceName = current.sourceName,
                    durationMs = current.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = current.durationMs
                )
            }
        }
    }

    fun exportVideo() {
        val current = _videoState.value
        if (current.sourceUri == null) return
        activeExportJob?.cancel()
        activeExportJob = viewModelScope.launch {
            _exportState.value = ExportUiState.Processing(0, "Pregătire export ${current.resolutionPreset.label}...", "")
            val result = exportEngine.exportVideo(current) { pct, stage, eta ->
                _exportState.value = ExportUiState.Processing(pct, stage, eta)
            }
            result.onSuccess { output ->
                val sizeLabel = if (output.fileSizeBytes > 0L) " · ${formatFileSize(output.fileSizeBytes)}" else ""
                val resLabel = if (output.actualWidth > 0 && output.actualHeight > 0) {
                    "${output.actualWidth}×${output.actualHeight}p"
                } else {
                    current.resolutionPreset.label
                }
                val hdrLabel = if (output.isHdr10Bit) "10-bit HDR" else if (current.hdrPopGain > 0.1f) "HDR+" else "SDR"
                val summary = "$resLabel · ${output.actualCodecTag} $hdrLabel$sizeLabel · ${current.audioPreset.badge}"
                _exportState.value = ExportUiState.Success(
                    outputUri = output.uri,
                    fileName = output.fileName,
                    summary = summary,
                    isVideo = true,
                    detailNote = output.resolutionNote
                )
                historyStore.addRecentProject(
                    RecentProjectRecord(
                        id = UUID.randomUUID().toString(),
                        title = output.fileName,
                        uriString = output.uri.toString(),
                        kind = MediaKind.VIDEO.name,
                        badge = "${output.actualCodecTag} $hdrLabel · ${current.audioPreset.badge}",
                        resolutionLabel = "$resLabel$sizeLabel",
                        timestampMs = System.currentTimeMillis()
                    )
                )
            }.onFailure { err ->
                _exportState.value = ExportUiState.Error(
                    err.localizedMessage ?: "Exportul video a eșuat."
                )
            }
        }
    }

    fun cancelExport() {
        activeExportJob?.cancel()
        activeExportJob = null
        exportEngine.cancelActiveExport()
        audioExportEngine.cancelActiveExport()
        _exportState.value = ExportUiState.Idle
    }

    fun loadAudio(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val info = MediaInspector.inspectUri(appContext, uri)
            _audioInfo.value = info
            val auto = buildAutoMasteredAudioState(info)
            _audioState.value = auto
            VideoEffectsFactory.configureAudioProcessor(liveStudioAudioProcessor, auto)
            _isBusy.value = false
        }
    }

    private fun buildAutoMasteredAudioState(info: InspectedMediaInfo): AudioEditState {
        val srcKbps = (info.audioBitrateBps / 1000).coerceAtLeast(0)
        val isLowBitrate = srcKbps in 1..192
        val targetBitrate = AudioBitratePreset.KBPS_320
        val sampleRatePreset = if (info.audioSampleRateHz >= 88200) {
            AudioSampleRatePreset.SR_96000
        } else {
            AudioSampleRatePreset.SR_48000
        }
        val nrStrength = if (isLowBitrate) 0.65f else 0.45f
        val hiResStrength = if (isLowBitrate) 0.78f else 0.42f
        val preset = AudioSpatialPreset.DOLBY_ATMOS_SURROUND
        val srcBitrateTxt = if (srcKbps > 0) "$srcKbps kbps" else info.audioCodec
        val summary = "Automat ($srcBitrateTxt → MP3 320 kbps Dolby Atmos): Atmos 3D · Zgomot -${(nrStrength * 100).toInt()}% · Hi-Res"

        return AudioEditState(
            sourceUri = info.uri,
            sourceName = info.displayName,
            sourceFormatLabel = "${info.audioCodec} · ${info.containerFormat}",
            sourceBitrateKbps = srcKbps,
            sourceSampleRateHz = info.audioSampleRateHz.takeIf { it > 0 } ?: 44_100,
            sourceChannels = info.audioChannels.takeIf { it > 0 } ?: 2,
            sourceFileSizeBytes = info.fileSizeBytes,
            durationMs = info.durationMs,
            trimStartMs = 0L,
            trimEndMs = info.durationMs,
            upscaleMode = UpscaleMode.AUTO,
            autoSummary = summary,
            audioPreset = preset,
            exportFormat = AudioExportFormat.MP3_ATMOS,
            bitratePreset = targetBitrate,
            sampleRatePreset = sampleRatePreset,
            noiseReductionStrength = nrStrength,
            deHumEnabled = true,
            hiResRestoreStrength = hiResStrength,
            spatialWidth = preset.spatialWidth,
            bassBoostDb = preset.bassBoostDb,
            warmthDb = preset.warmthDb,
            clarityDb = preset.clarityDb,
            airDb = preset.airDb,
            reverbMix = preset.reverbMix,
            vocalFocusStrength = preset.vocalFocus,
            masterGainDb = preset.masterGainDb,
            loudnessNormalize = true
        )
    }

    fun setAudioUpscaleMode(mode: UpscaleMode) {
        val info = _audioInfo.value
        if (mode == UpscaleMode.AUTO && info != null) {
            val auto = buildAutoMasteredAudioState(info)
            _audioState.value = auto
            VideoEffectsFactory.configureAudioProcessor(liveStudioAudioProcessor, auto)
        } else {
            updateAudioState { it.copy(upscaleMode = mode) }
        }
    }

    fun updateAudioState(transform: (AudioEditState) -> AudioEditState) {
        _audioState.update { current ->
            val updated = transform(current)
            VideoEffectsFactory.configureAudioProcessor(liveStudioAudioProcessor, updated)
            updated
        }
    }

    fun applyAudioStudioPreset(preset: AudioSpatialPreset) {
        updateAudioState {
            it.copy(
                audioPreset = preset,
                spatialWidth = preset.spatialWidth,
                bassBoostDb = preset.bassBoostDb,
                warmthDb = preset.warmthDb,
                clarityDb = preset.clarityDb,
                airDb = preset.airDb,
                reverbMix = preset.reverbMix,
                vocalFocusStrength = preset.vocalFocus,
                masterGainDb = preset.masterGainDb
            )
        }
    }

    fun resetAudioEdits() {
        val info = _audioInfo.value
        if (info != null) {
            val auto = buildAutoMasteredAudioState(info)
            _audioState.value = auto
            VideoEffectsFactory.configureAudioProcessor(liveStudioAudioProcessor, auto)
        } else {
            val current = _audioState.value
            updateAudioState {
                AudioEditState(
                    sourceUri = current.sourceUri,
                    sourceName = current.sourceName,
                    durationMs = current.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = current.durationMs
                )
            }
        }
    }

    fun launchDemoAudio(onReady: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = audioExportEngine.generateDemoNoisyAudioClip()
            _isBusy.value = false
            result.onSuccess { uri ->
                loadAudio(uri)
                onReady()
            }.onFailure { err ->
                _exportState.value = ExportUiState.Error(
                    err.localizedMessage ?: "Nu s-a putut genera clipul audio demo."
                )
            }
        }
    }

    fun exportAudio() {
        val current = _audioState.value
        if (current.sourceUri == null) return
        activeExportJob?.cancel()
        activeExportJob = viewModelScope.launch {
            _exportState.value = ExportUiState.Processing(0, "Pregătire masterizare Dolby Atmos...", "")
            val result = audioExportEngine.exportAudio(current) { pct, stage, eta ->
                _exportState.value = ExportUiState.Processing(pct, stage, eta)
            }
            result.onSuccess { output ->
                val sizeLabel = if (output.fileSizeBytes > 0L) " · ${formatFileSize(output.fileSizeBytes)}" else ""
                val summary = "${output.actualFormat.shortBadge} · ${output.actualBitrateKbps} kbps · ${output.actualSampleRateHz / 1000} kHz · ${current.audioPreset.badge}$sizeLabel"
                _exportState.value = ExportUiState.Success(
                    outputUri = output.uri,
                    fileName = output.fileName,
                    summary = summary,
                    isVideo = false,
                    isAudio = true
                )
                historyStore.addRecentProject(
                    RecentProjectRecord(
                        id = UUID.randomUUID().toString(),
                        title = output.fileName,
                        uriString = output.uri.toString(),
                        kind = MediaKind.AUDIO.name,
                        badge = "${output.actualBitrateKbps} kbps · ${current.audioPreset.badge}",
                        resolutionLabel = "${output.actualFormat.shortBadge}$sizeLabel",
                        timestampMs = System.currentTimeMillis()
                    )
                )
            }.onFailure { err ->
                _exportState.value = ExportUiState.Error(
                    err.localizedMessage ?: "Exportul audio a eșuat."
                )
            }
        }
    }

    fun updatePhotoState(transform: (PhotoEditState) -> PhotoEditState) {
        var pixelPassChanged = false
        var updatedState: PhotoEditState? = null
        _photoState.update { prev ->
            val next = transform(prev)
            pixelPassChanged = hasPixelPassChanged(prev, next)
            updatedState = next
            next
        }
        if (pixelPassChanged) {
            updatedState?.let { schedulePhotoPixelPreviewRender(it, immediate = false) }
        }
    }

    fun addPhotoHealSpot(normX: Float, normY: Float) {
        updatePhotoState { current ->
            val nextSpots = current.healSpots + HealSpot(
                normX = normX.coerceIn(0f, 1f),
                normY = normY.coerceIn(0f, 1f),
                radiusNorm = current.spotHealBrushRadius
            )
            current.copy(healSpots = nextSpots)
        }
    }

    fun undoPhotoHealSpot() {
        updatePhotoState { current ->
            if (current.healSpots.isEmpty()) current
            else current.copy(healSpots = current.healSpots.dropLast(1))
        }
    }

    fun clearPhotoHealSpots() {
        updatePhotoState { current -> current.copy(healSpots = emptyList()) }
    }

    private fun hasPixelPassChanged(prev: PhotoEditState, next: PhotoEditState): Boolean {
        return prev.skinCleanStrength != next.skinCleanStrength ||
            prev.skinSmoothStrength != next.skinSmoothStrength ||
            prev.healSpots != next.healSpots ||
            prev.oldPhotoRestoreStrength != next.oldPhotoRestoreStrength ||
            prev.colorizeStrength != next.colorizeStrength ||
            prev.colorizeStyle != next.colorizeStyle
    }

    private fun schedulePhotoPixelPreviewRender(state: PhotoEditState, immediate: Boolean) {
        val src = _photoSourceBitmap.value ?: return
        photoRenderJob?.cancel()
        photoRenderJob = viewModelScope.launch {
            if (!immediate) delay(60L)
            val rendered = PhotoProcessor.renderRestoredPreviewBitmap(src, state)
            _photoPreviewBitmap.value = rendered
        }
    }

    fun applyPhotoLut(lut: ColorLutPreset) {
        _photoState.update { it.copy(lutPreset = lut) }
    }

    fun resetPhotoEdits() {
        val info = _photoInfo.value
        if (info != null) {
            val resetState = buildAutoUpscaledPhotoState(
                info = info,
                isMonochrome = _photoState.value.isMonochromeSource
            )
            _photoState.value = resetState
            schedulePhotoPixelPreviewRender(resetState, immediate = true)
        } else {
            val current = _photoState.value
            val resetState = PhotoEditState(
                sourceUri = current.sourceUri,
                sourceName = current.sourceName
            )
            _photoState.value = resetState
            schedulePhotoPixelPreviewRender(resetState, immediate = true)
        }
    }

    fun exportPhoto() {
        val current = _photoState.value
        if (current.sourceUri == null) return
        viewModelScope.launch {
            _exportState.value = ExportUiState.Processing(5, "Pregătire randare foto HDR...")
            val result = PhotoProcessor.exportPhotoToGallery(appContext, current) { pct, stage ->
                _exportState.value = ExportUiState.Processing(pct, stage)
            }
            result.onSuccess { (uri, name) ->
                val summary = "${current.resolutionPreset.label} · ${current.exportFormat.label}"
                _exportState.value = ExportUiState.Success(
                    outputUri = uri,
                    fileName = name,
                    summary = summary,
                    isVideo = false
                )
                historyStore.addRecentProject(
                    RecentProjectRecord(
                        id = UUID.randomUUID().toString(),
                        title = name,
                        uriString = uri.toString(),
                        kind = MediaKind.PHOTO.name,
                        badge = current.exportFormat.extension.uppercase(),
                        resolutionLabel = current.resolutionPreset.label,
                        timestampMs = System.currentTimeMillis()
                    )
                )
            }.onFailure { err ->
                _exportState.value = ExportUiState.Error(
                    err.localizedMessage ?: "Salvarea fotografiei a eșuat."
                )
            }
        }
    }

    fun dismissExportDialog() {
        _exportState.value = ExportUiState.Idle
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyStore.clearHistory()
        }
    }

    override fun onCleared() {
        super.onCleared()
        photoRenderJob?.cancel()
        exportEngine.cancelActiveExport()
        audioExportEngine.cancelActiveExport()
    }
}
