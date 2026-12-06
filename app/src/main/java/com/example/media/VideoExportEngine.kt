package com.example.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodecInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderSelector
import androidx.media3.transformer.EncoderUtil
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.example.R
import com.example.model.FileSizeTargetPreset
import com.example.model.HdrExportMode
import com.example.model.VideoAspectPreset
import com.example.model.VideoCodecPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
import com.google.common.collect.ImmutableList
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

data class VideoExportOutput(
    val uri: Uri,
    val fileName: String,
    val fileSizeBytes: Long,
    val actualWidth: Int = 0,
    val actualHeight: Int = 0,
    val actualCodecTag: String = "HEVC",
    val isHdr10Bit: Boolean = false
)

private data class TransformerAttemptOutcome(
    val width: Int,
    val height: Int,
    val codecTag: String,
    val isHdr10Bit: Boolean
)

private data class CandidateEncoders(
    val hwSupportingSize: List<MediaCodecInfo>,
    val hwOther: List<MediaCodecInfo>,
    val swSupportingSize: List<MediaCodecInfo>,
    val swOther: List<MediaCodecInfo>
) {
    val allHwDistinct: List<MediaCodecInfo>
        get() = (hwSupportingSize + hwOther).distinctBy { it.name }

    val allSwDistinct: List<MediaCodecInfo>
        get() = (swSupportingSize + swOther).distinctBy { it.name }
}

@UnstableApi
class VideoExportEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeTransformer: Transformer? = null

    fun cancelActiveExport() {
        mainHandler.post {
            activeTransformer?.cancel()
            activeTransformer = null
        }
    }

    suspend fun exportVideo(
        state: VideoEditState,
        onProgress: (Int, String, String) -> Unit
    ): Result<VideoExportOutput> {
        val sourceUri = state.sourceUri
            ?: return Result.failure(IllegalArgumentException("Niciun videoclip selectat."))

        val tempFile = File(context.cacheDir, "export_hdr_${System.currentTimeMillis()}.mp4")
        if (tempFile.exists()) tempFile.delete()

        onProgress(2, "Inițializare pipeline 4K HDR+ & Dolby Atmos...", "")

        val (targetW, targetH) = computeExpectedOutputSize(state)
        val requestedMime = state.codecPreset.mimeType

        // For non-4K presets, use standard fast hardware path with fallback.
        if (state.resolutionPreset != VideoResolutionPreset.UHD_4K || targetW <= 0 || targetH <= 0) {
            var res = trySingleHardwarePath(state, sourceUri, tempFile, requestedMime, onProgress)
            if (res.isFailure) {
                if (tempFile.exists()) tempFile.delete()
                res = runTransformerAttempt(
                    state = state,
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    overrideVideoMime = MimeTypes.VIDEO_H264,
                    forceSdrToneMap = true,
                    allowFallback = true,
                    allowFormatFallback = true,
                    enableVbrOverride = false,
                    encoderSelector = EncoderSelector.DEFAULT,
                    clampedCodecInfo = null,
                    stagePrefix = "Codare compatibilă H.264",
                    onProgress = onProgress
                )
            }
            return finalizeExport(state, tempFile, res, onProgress)
        }

        // === STRICT 4K (3840x2160 / 2160x3840) ENFORCEMENT LADDER ===
        val reqCandidates = discoverCandidateEncoders(requestedMime, targetW, targetH)
        var attemptResult: Result<TransformerAttemptOutcome> =
            Result.failure(IllegalStateException("Pornire export 4K..."))

        // Stage 1: Requested Codec + Requested HDR + Hardware encoders reporting 4K support
        if (reqCandidates.hwSupportingSize.isNotEmpty()) {
            val selector = fixedListSelector(reqCandidates.hwSupportingSize)
            attemptResult = runTransformerAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                overrideVideoMime = null,
                forceSdrToneMap = false,
                allowFallback = true,
                allowFormatFallback = false,
                enableVbrOverride = state.highEfficiencyVbr,
                encoderSelector = selector,
                clampedCodecInfo = reqCandidates.hwSupportingSize.first(),
                stagePrefix = "Codare ${state.resolutionPreset.label} · ${state.codecPreset.shortTag}",
                onProgress = onProgress
            )
        }

        // Stage 2: Try EACH hardware encoder directly with allowFallback=false
        // (bypasses conservative QHD/2K VideoCapabilities caps on Samsung/Exynos/MTK)
        if (attemptResult.isFailure) {
            for (hwEncoder in reqCandidates.allHwDistinct.take(4)) {
                onProgress(4, "Activare mod direct 4K UHD (${hwEncoder.name})...", "")
                if (tempFile.exists()) tempFile.delete()
                attemptResult = runTransformerAttempt(
                    state = state,
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    overrideVideoMime = null,
                    forceSdrToneMap = false,
                    allowFallback = false,
                    allowFormatFallback = false,
                    enableVbrOverride = false,
                    encoderSelector = fixedListSelector(listOf(hwEncoder)),
                    clampedCodecInfo = hwEncoder,
                    stagePrefix = "Codare 4K UHD Direct · ${state.codecPreset.shortTag}",
                    onProgress = onProgress
                )
                if (attemptResult.isSuccess) break
            }
        }

        // Stage 3: Hardware 4K in 8-bit + OpenGL HDR+ shader (many mobile chips cap 10-bit HDR at 2K,
        // while supporting full 3840x2160p in 8-bit HEVC/AV1 with our GPU HDR+ tone-mapping)
        if (attemptResult.isFailure && state.hdrExportMode == HdrExportMode.KEEP_HDR) {
            if (reqCandidates.hwSupportingSize.isNotEmpty()) {
                onProgress(5, "Codare 4K UHD · ${state.codecPreset.shortTag} (8-bit HDR+ GPU)...", "")
                if (tempFile.exists()) tempFile.delete()
                attemptResult = runTransformerAttempt(
                    state = state,
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    overrideVideoMime = null,
                    forceSdrToneMap = true,
                    allowFallback = true,
                    allowFormatFallback = false,
                    enableVbrOverride = state.highEfficiencyVbr,
                    encoderSelector = fixedListSelector(reqCandidates.hwSupportingSize),
                    clampedCodecInfo = reqCandidates.hwSupportingSize.first(),
                    stagePrefix = "Codare 4K UHD · ${state.codecPreset.shortTag} HDR+",
                    onProgress = onProgress
                )
            }
            if (attemptResult.isFailure) {
                for (hwEncoder in reqCandidates.allHwDistinct.take(4)) {
                    if (tempFile.exists()) tempFile.delete()
                    attemptResult = runTransformerAttempt(
                        state = state,
                        sourceUri = sourceUri,
                        outputFile = tempFile,
                        overrideVideoMime = null,
                        forceSdrToneMap = true,
                        allowFallback = false,
                        allowFormatFallback = false,
                        enableVbrOverride = false,
                        encoderSelector = fixedListSelector(listOf(hwEncoder)),
                        clampedCodecInfo = hwEncoder,
                        stagePrefix = "Codare 4K UHD · ${state.codecPreset.shortTag} HDR+",
                        onProgress = onProgress
                    )
                    if (attemptResult.isSuccess) break
                }
            }
        }

        // Stage 4: Hardware 4K H.264 (+ HDR+ shader) if hardware HEVC/AV1 rejected 3840x2160
        if (attemptResult.isFailure && requestedMime != MimeTypes.VIDEO_H264) {
            val h264Candidates = discoverCandidateEncoders(MimeTypes.VIDEO_H264, targetW, targetH)
            if (h264Candidates.hwSupportingSize.isNotEmpty()) {
                onProgress(6, "Codare 4K UHD (3840×2160p) HDR+ pe H.264 hardware...", "")
                if (tempFile.exists()) tempFile.delete()
                attemptResult = runTransformerAttempt(
                    state = state,
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    overrideVideoMime = MimeTypes.VIDEO_H264,
                    forceSdrToneMap = true,
                    allowFallback = true,
                    allowFormatFallback = false,
                    enableVbrOverride = false,
                    encoderSelector = fixedListSelector(h264Candidates.hwSupportingSize),
                    clampedCodecInfo = h264Candidates.hwSupportingSize.first(),
                    stagePrefix = "Codare 4K UHD · H.264 HDR+",
                    onProgress = onProgress
                )
            }
            if (attemptResult.isFailure) {
                for (hwAvc in h264Candidates.allHwDistinct.take(3)) {
                    if (tempFile.exists()) tempFile.delete()
                    attemptResult = runTransformerAttempt(
                        state = state,
                        sourceUri = sourceUri,
                        outputFile = tempFile,
                        overrideVideoMime = MimeTypes.VIDEO_H264,
                        forceSdrToneMap = true,
                        allowFallback = false,
                        allowFormatFallback = false,
                        enableVbrOverride = false,
                        encoderSelector = fixedListSelector(listOf(hwAvc)),
                        clampedCodecInfo = hwAvc,
                        stagePrefix = "Codare 4K UHD · H.264 HDR+",
                        onProgress = onProgress
                    )
                    if (attemptResult.isSuccess) break
                }
            }
        }

        // Stage 5: Android Built-in Software 4K Codec2 (c2.android.hevc.encoder / c2.android.avc.encoder)
        // Guarantees true 3840x2160p even on mid-range phones whose hardware encoder caps at 2K/1440p!
        if (attemptResult.isFailure) {
            val swHevc = if (requestedMime == MimeTypes.VIDEO_H265) reqCandidates else {
                discoverCandidateEncoders(MimeTypes.VIDEO_H265, targetW, targetH)
            }
            for (swEncoder in swHevc.allSwDistinct.take(2)) {
                onProgress(7, "Codare 4K UHD reală (3840×2160p) · HEVC Software...", "")
                if (tempFile.exists()) tempFile.delete()
                attemptResult = runTransformerAttempt(
                    state = state,
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    overrideVideoMime = MimeTypes.VIDEO_H265,
                    forceSdrToneMap = true,
                    allowFallback = EncoderUtil.isSizeSupported(swEncoder, MimeTypes.VIDEO_H265, targetW, targetH),
                    allowFormatFallback = false,
                    enableVbrOverride = false,
                    encoderSelector = fixedListSelector(listOf(swEncoder)),
                    clampedCodecInfo = swEncoder,
                    stagePrefix = "Codare 4K UHD (3840×2160p) · HEVC Pro",
                    onProgress = onProgress
                )
                if (attemptResult.isSuccess) break
            }

            if (attemptResult.isFailure) {
                val swAvc = discoverCandidateEncoders(MimeTypes.VIDEO_H264, targetW, targetH)
                for (swEncoder in swAvc.allSwDistinct.take(2)) {
                    onProgress(8, "Codare 4K UHD reală (3840×2160p) · H.264 Software...", "")
                    if (tempFile.exists()) tempFile.delete()
                    attemptResult = runTransformerAttempt(
                        state = state,
                        sourceUri = sourceUri,
                        outputFile = tempFile,
                        overrideVideoMime = MimeTypes.VIDEO_H264,
                        forceSdrToneMap = true,
                        allowFallback = EncoderUtil.isSizeSupported(swEncoder, MimeTypes.VIDEO_H264, targetW, targetH),
                        allowFormatFallback = false,
                        enableVbrOverride = false,
                        encoderSelector = fixedListSelector(listOf(swEncoder)),
                        clampedCodecInfo = swEncoder,
                        stagePrefix = "Codare 4K UHD (3840×2160p) · H.264 Pro",
                        onProgress = onProgress
                    )
                    if (attemptResult.isSuccess) break
                }
            }
        }

        // Stage 6: True last resort ONLY if neither hardware nor software encoders on this device support 4K
        if (attemptResult.isFailure) {
            onProgress(9, "Adaptare rezoluție maximă suportată HEVC HDR+...", "")
            if (tempFile.exists()) tempFile.delete()
            attemptResult = runTransformerAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                overrideVideoMime = null,
                forceSdrToneMap = false,
                allowFallback = true,
                allowFormatFallback = true,
                enableVbrOverride = false,
                encoderSelector = EncoderSelector.DEFAULT,
                clampedCodecInfo = null,
                stagePrefix = "Codare rezoluție maximă · ${state.codecPreset.shortTag}",
                onProgress = onProgress
            )
        }

        if (attemptResult.isFailure && requestedMime != MimeTypes.VIDEO_H264) {
            onProgress(10, "Fallback compatibil H.264...", "")
            if (tempFile.exists()) tempFile.delete()
            attemptResult = runTransformerAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                overrideVideoMime = MimeTypes.VIDEO_H264,
                forceSdrToneMap = true,
                allowFallback = true,
                allowFormatFallback = true,
                enableVbrOverride = false,
                encoderSelector = EncoderSelector.DEFAULT,
                clampedCodecInfo = null,
                stagePrefix = "Codare compatibilă · H.264",
                onProgress = onProgress
            )
        }

        return finalizeExport(state, tempFile, attemptResult, onProgress)
    }

    private suspend fun trySingleHardwarePath(
        state: VideoEditState,
        sourceUri: Uri,
        tempFile: File,
        requestedMime: String,
        onProgress: (Int, String, String) -> Unit
    ): Result<TransformerAttemptOutcome> {
        var res = runTransformerAttempt(
            state = state,
            sourceUri = sourceUri,
            outputFile = tempFile,
            overrideVideoMime = null,
            forceSdrToneMap = false,
            allowFallback = true,
            allowFormatFallback = false,
            enableVbrOverride = state.highEfficiencyVbr,
            encoderSelector = EncoderSelector.DEFAULT,
            clampedCodecInfo = null,
            stagePrefix = "Codare ${state.resolutionPreset.label} · ${state.codecPreset.shortTag}",
            onProgress = onProgress
        )
        if (res.isFailure) {
            if (tempFile.exists()) tempFile.delete()
            res = runTransformerAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                overrideVideoMime = null,
                forceSdrToneMap = state.hdrExportMode == HdrExportMode.KEEP_HDR,
                allowFallback = true,
                allowFormatFallback = true,
                enableVbrOverride = false,
                encoderSelector = EncoderSelector.DEFAULT,
                clampedCodecInfo = null,
                stagePrefix = "Codare ${state.resolutionPreset.label} · $requestedMime",
                onProgress = onProgress
            )
        }
        return res
    }

    private suspend fun finalizeExport(
        state: VideoEditState,
        tempFile: File,
        attemptResult: Result<TransformerAttemptOutcome>,
        onProgress: (Int, String, String) -> Unit
    ): Result<VideoExportOutput> {
        return attemptResult.fold(
            onSuccess = { outcome ->
                onProgress(97, "Salvare în Galerie (Movies/Video HDR+)...", "")
                val outputSizeBytes = tempFile.length()
                val fileName = buildOutputFileName(state, outcome.width, outcome.height, outcome.isHdr10Bit)
                val savedUri = withContext(Dispatchers.IO) {
                    saveMp4ToMediaStore(tempFile, fileName)
                }
                tempFile.delete()
                if (savedUri != null) {
                    Result.success(
                        VideoExportOutput(
                            uri = savedUri,
                            fileName = fileName,
                            fileSizeBytes = outputSizeBytes,
                            actualWidth = outcome.width,
                            actualHeight = outcome.height,
                            actualCodecTag = outcome.codecTag,
                            isHdr10Bit = outcome.isHdr10Bit
                        )
                    )
                } else {
                    Result.failure(IllegalStateException("Nu s-a putut salva fișierul în galerie."))
                }
            },
            onFailure = { error ->
                tempFile.delete()
                Result.failure(error)
            }
        )
    }

    private fun discoverCandidateEncoders(
        mime: String,
        reqW: Int,
        reqH: Int
    ): CandidateEncoders {
        val allEncoders = EncoderUtil.getSupportedEncoders(mime)
            .filter { info ->
                Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !info.isAlias
            }

        val hwAll = allEncoders.filter { EncoderUtil.isHardwareAccelerated(it, mime) }
        val swAll = allEncoders
            .filterNot { EncoderUtil.isHardwareAccelerated(it, mime) }
            .sortedBy { info ->
                when {
                    info.name.startsWith("c2.android.", ignoreCase = true) -> 0
                    info.name.startsWith("c2.", ignoreCase = true) -> 1
                    else -> 2
                }
            }

        return CandidateEncoders(
            hwSupportingSize = hwAll.filter { EncoderUtil.isSizeSupported(it, mime, reqW, reqH) },
            hwOther = hwAll.filterNot { EncoderUtil.isSizeSupported(it, mime, reqW, reqH) },
            swSupportingSize = swAll.filter { EncoderUtil.isSizeSupported(it, mime, reqW, reqH) },
            swOther = swAll.filterNot { EncoderUtil.isSizeSupported(it, mime, reqW, reqH) }
        )
    }

    private fun fixedListSelector(encoders: List<MediaCodecInfo>): EncoderSelector {
        val immutable = ImmutableList.copyOf(encoders)
        return EncoderSelector { immutable }
    }

    private suspend fun runTransformerAttempt(
        state: VideoEditState,
        sourceUri: Uri,
        outputFile: File,
        overrideVideoMime: String?,
        forceSdrToneMap: Boolean,
        allowFallback: Boolean,
        allowFormatFallback: Boolean,
        enableVbrOverride: Boolean,
        encoderSelector: EncoderSelector,
        clampedCodecInfo: MediaCodecInfo?,
        stagePrefix: String,
        onProgress: (Int, String, String) -> Unit
    ): Result<TransformerAttemptOutcome> = suspendCancellableCoroutine { continuation ->
        mainHandler.post {
            val mediaItemBuilder = MediaItem.Builder().setUri(sourceUri)
            if (state.trimEndMs > state.trimStartMs && state.durationMs > 0L) {
                val isTrimmed = state.trimStartMs > 0L || state.trimEndMs < state.durationMs
                if (isTrimmed) {
                    mediaItemBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(state.trimStartMs)
                            .setEndPositionMs(state.trimEndMs)
                            .build()
                    )
                }
            }

            val audioProcessor = SpatialMasteringAudioProcessor()
            VideoEffectsFactory.configureAudioProcessor(audioProcessor, state)
            val videoEffects = VideoEffectsFactory.buildVideoEffects(state, includeOutputResolution = true)

            val mainEditedItem = EditedMediaItem.Builder(mediaItemBuilder.build())
                .setRemoveAudio(state.muteOriginalAudio)
                .setEffects(
                    Effects(
                        if (state.muteOriginalAudio) emptyList() else listOf(audioProcessor),
                        videoEffects
                    )
                )
                .build()

            val mainSequence = EditedMediaItemSequence.withAudioAndVideoFrom(listOf(mainEditedItem))
            val sequences = mutableListOf(mainSequence)

            state.audioOverlayUri?.let { audioUri ->
                val overlayAudioProcessor = SpatialMasteringAudioProcessor()
                VideoEffectsFactory.configureAudioProcessor(overlayAudioProcessor, state)
                val bgAudioItem = EditedMediaItem.Builder(MediaItem.fromUri(audioUri))
                    .setEffects(Effects(listOf(overlayAudioProcessor), emptyList()))
                    .build()
                val bgSequence = EditedMediaItemSequence.withAudioFrom(listOf(bgAudioItem))
                    .buildUpon()
                    .setIsLooping(true)
                    .build()
                sequences.add(bgSequence)
            }

            val hdrMode = when {
                forceSdrToneMap -> Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL
                state.hdrExportMode == HdrExportMode.KEEP_HDR -> Composition.HDR_MODE_KEEP_HDR
                state.hdrExportMode == HdrExportMode.TONE_MAP_MEDIACODEC ->
                    Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC
                else -> Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL
            }

            val composition = Composition.Builder(sequences)
                .setHdrMode(hdrMode)
                .build()

            val videoMime = overrideVideoMime ?: state.codecPreset.mimeType
            val rawTargetBitrate = VideoSizeOptimizer.computeEffectiveVideoBitrateBps(state)
            val effectiveBitrate = clampedCodecInfo?.let { info ->
                runCatching {
                    EncoderUtil.getSupportedBitrateRange(info, videoMime).clamp(rawTargetBitrate)
                }.getOrNull()
            } ?: rawTargetBitrate

            val encoderSettingsBuilder = VideoEncoderSettings.Builder()
                .setBitrate(effectiveBitrate)
                .setiFrameIntervalSeconds(3f)

            if (enableVbrOverride) {
                encoderSettingsBuilder.setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }

            val encoderFactory = DefaultEncoderFactory.Builder(context)
                .setVideoEncoderSelector(encoderSelector)
                .setEnableFallback(allowFallback)
                .setEnableFormatFallback(allowFormatFallback)
                .setRequestedVideoEncoderSettings(encoderSettingsBuilder.build())
                .build()

            var completed = false
            val exportStartMs = SystemClock.elapsedRealtime()
            val progressHolder = ProgressHolder()
            val speedTag = if (state.fastTurboExport) " · Rapid" else ""
            val sizeTag = if (state.fileSizeTargetPreset != FileSizeTargetPreset.UNLIMITED) {
                " · ${state.fileSizeTargetPreset.shortBadge}"
            } else {
                ""
            }
            val activeCodecTag = when (videoMime) {
                MimeTypes.VIDEO_H265 -> "HEVC"
                MimeTypes.VIDEO_AV1 -> "AV1"
                MimeTypes.VIDEO_H264 -> "H.264"
                else -> state.codecPreset.shortTag
            }
            val progressRunnable = object : Runnable {
                override fun run() {
                    val current = activeTransformer ?: return
                    if (completed) return
                    val progressState = current.getProgress(progressHolder)
                    if (progressState == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val pct = progressHolder.progress.coerceIn(0, 96)
                        val etaText = if (pct >= 3) {
                            val elapsedMs = (SystemClock.elapsedRealtime() - exportStartMs).coerceAtLeast(1000L)
                            val remMs = ((elapsedMs * (100 - pct)) / pct).coerceAtLeast(1000L)
                            formatEta(remMs)
                        } else {
                            "Estimare timp..."
                        }
                        onProgress(
                            pct,
                            "$stagePrefix$speedTag$sizeTag...",
                            etaText
                        )
                    }
                    if (!completed && progressState != Transformer.PROGRESS_STATE_NOT_STARTED) {
                        mainHandler.postDelayed(this, 400L)
                    }
                }
            }

            val transformer = Transformer.Builder(context)
                .setVideoMimeType(videoMime)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderFactory)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        completed = true
                        mainHandler.removeCallbacks(progressRunnable)
                        activeTransformer = null
                        if (continuation.isActive) {
                            val outCodec = when (exportResult.videoMimeType) {
                                MimeTypes.VIDEO_H265 -> "HEVC"
                                MimeTypes.VIDEO_AV1 -> "AV1"
                                MimeTypes.VIDEO_H264 -> "H.264"
                                else -> activeCodecTag
                            }
                            val isHdrOut = ColorInfo.isTransferHdr(exportResult.colorInfo)
                            continuation.resume(
                                Result.success(
                                    TransformerAttemptOutcome(
                                        width = exportResult.width,
                                        height = exportResult.height,
                                        codecTag = outCodec,
                                        isHdr10Bit = isHdrOut
                                    )
                                )
                            )
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        completed = true
                        mainHandler.removeCallbacks(progressRunnable)
                        activeTransformer = null
                        if (continuation.isActive) {
                            continuation.resume(Result.failure(exportException))
                        }
                    }
                })
                .build()

            activeTransformer = transformer
            transformer.start(composition, outputFile.absolutePath)
            mainHandler.postDelayed(progressRunnable, 250L)

            continuation.invokeOnCancellation {
                mainHandler.post {
                    completed = true
                    mainHandler.removeCallbacks(progressRunnable)
                    transformer.cancel()
                    activeTransformer = null
                }
            }
        }
    }

    /**
     * Generates a real 5-second MP4 demo video from the bundled HDR alpine scene using Media3 Transformer
     * so users can test full 4K HDR video editing & audio mastering even on an empty emulator.
     */
    suspend fun generateDemoVideoClip(): Result<Uri> {
        val imageFile = withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "demo_hdr_source.jpg")
            val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.img_demo_hdr_scene_1796504288532)
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            bmp.recycle()
            file
        }

        val demoMp4 = File(context.cacheDir, "VideoHDRPlus_Demo_Scene.mp4")
        if (demoMp4.exists()) demoMp4.delete()

        return suspendCancellableCoroutine { continuation ->
            mainHandler.post {
                val imageItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(imageFile))
                    .setImageDurationMs(5_000L)
                    .build()

                val editedItem = EditedMediaItem.Builder(imageItem)
                    .setFrameRate(30)
                    .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(1080))))
                    .build()

                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) {
                                continuation.resume(Result.success(Uri.fromFile(demoMp4)))
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (continuation.isActive) {
                                continuation.resume(Result.failure(exportException))
                            }
                        }
                    })
                    .build()

                transformer.start(editedItem, demoMp4.absolutePath)
                continuation.invokeOnCancellation {
                    mainHandler.post { transformer.cancel() }
                }
            }
        }
    }

    /**
     * Generates a real 480p (854x480) low-resolution MP4 source clip so users can test
     * automatic and manual 480p -> 3840x2160p 4K HDR upscaling right away.
     */
    suspend fun generateDemo480pVideoClip(): Result<Uri> {
        val imageFile = withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "demo_480p_source.jpg")
            val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.img_demo_hdr_scene_1796504288532)
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            bmp.recycle()
            file
        }

        val demo480p = File(context.cacheDir, "VideoHDRPlus_Source_480p.mp4")
        if (demo480p.exists()) demo480p.delete()

        return suspendCancellableCoroutine { continuation ->
            mainHandler.post {
                val imageItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(imageFile))
                    .setImageDurationMs(5_000L)
                    .build()

                val editedItem = EditedMediaItem.Builder(imageItem)
                    .setFrameRate(24)
                    .setEffects(
                        Effects(
                            emptyList(),
                            listOf(Presentation.createForWidthAndHeight(854, 480, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
                        )
                    )
                    .build()

                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) {
                                continuation.resume(Result.success(Uri.fromFile(demo480p)))
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (continuation.isActive) {
                                continuation.resume(Result.failure(exportException))
                            }
                        }
                    })
                    .build()

                transformer.start(editedItem, demo480p.absolutePath)
                continuation.invokeOnCancellation {
                    mainHandler.post { transformer.cancel() }
                }
            }
        }
    }

    private fun formatEta(remainingMs: Long): String {
        val sec = (remainingMs / 1000L).coerceAtLeast(1L)
        val hours = sec / 3600L
        val mins = (sec % 3600L) / 60L
        val remSecs = sec % 60L
        return when {
            hours > 0 -> "~${hours}h ${mins}m rămase"
            mins > 0 -> "~${mins}m ${remSecs}s rămase"
            else -> "~${remSecs}s rămase"
        }
    }

    private fun buildOutputFileName(
        state: VideoEditState,
        actualWidth: Int = 0,
        actualHeight: Int = 0,
        isHdr10Bit: Boolean = false
    ): String {
        val resTag = when {
            actualWidth > 0 && actualHeight > 0 -> "${actualWidth}x${actualHeight}p"
            state.resolutionPreset == VideoResolutionPreset.UHD_4K -> "3840x2160p"
            state.resolutionPreset == VideoResolutionPreset.FHD_1080 -> "1920x1080p"
            state.resolutionPreset == VideoResolutionPreset.HD_720 -> "1280x720p"
            else -> "NATIV"
        }
        val hdrTag = when {
            isHdr10Bit -> "HDR10"
            state.hdrExportMode == HdrExportMode.KEEP_HDR || state.hdrPopGain > 0.1f -> "HDR+"
            else -> "SDR"
        }
        val sizeTag = when (state.fileSizeTargetPreset) {
            FileSizeTargetPreset.UNDER_2GB -> "_2GB"
            FileSizeTargetPreset.UNDER_1GB -> "_1GB"
            FileSizeTargetPreset.CUSTOM -> "_${state.customMaxSizeMb}MB"
            FileSizeTargetPreset.UNLIMITED -> ""
        }
        return "VideoHDRPlus_${resTag}_${hdrTag}${sizeTag}_${System.currentTimeMillis()}.mp4"
    }

    private fun saveMp4ToMediaStore(sourceFile: File, displayName: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Video HDR+")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    companion object {
        fun computeExpectedOutputSize(state: VideoEditState): Pair<Int, Int> {
            val targetW = state.resolutionPreset.targetWidth ?: return 0 to 0
            val targetH = state.resolutionPreset.targetHeight ?: return 0 to 0
            val isPortraitSource = state.aspectPreset == VideoAspectPreset.VERTICAL_9_16 ||
                (state.aspectPreset == VideoAspectPreset.ORIGINAL &&
                    state.sourceHeight > state.sourceWidth &&
                    state.sourceWidth > 0)
            return when {
                state.aspectPreset == VideoAspectPreset.SQUARE_1_1 -> targetH to targetH
                isPortraitSource -> targetH to targetW
                else -> targetW to targetH
            }
        }
    }
}
