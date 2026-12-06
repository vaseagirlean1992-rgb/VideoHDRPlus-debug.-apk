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
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.example.R
import com.example.model.FileSizeTargetPreset
import com.example.model.HdrExportMode
import com.example.model.VideoCodecPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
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

        // Attempt 1: Requested codec (HEVC) + HDR mode + strict requested resolution (no silent 2K/1080p downscale)
        var attemptResult = runTransformerAttempt(
            state = state,
            sourceUri = sourceUri,
            outputFile = tempFile,
            overrideVideoMime = null,
            forceSdrToneMap = false,
            allowFallback = true,
            allowFormatFallback = false,
            enableVbrOverride = state.highEfficiencyVbr,
            capFrameRate30 = false,
            onProgress = onProgress
        )

        // Attempt 2: Bypass conservative VideoCapabilities size cap (allowFallback=false) so hardware 4K HEVC is tried directly
        if (attemptResult.isFailure) {
            onProgress(4, "Activare mod direct 4K UHD hardware...", "")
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
                capFrameRate30 = true,
                onProgress = onProgress
            )
        }

        // Attempt 3: When exporting 4K UHD and hardware HEVC rejected 3840x2160, prefer true 4K H.264 (+ HDR+ shader) over 2K downscale
        if (attemptResult.isFailure && state.resolutionPreset == VideoResolutionPreset.UHD_4K && state.codecPreset != VideoCodecPreset.AVC_H264) {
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
                capFrameRate30 = true,
                onProgress = onProgress
            )

            if (attemptResult.isFailure) {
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
                    capFrameRate30 = true,
                    onProgress = onProgress
                )
            }
        }

        // Attempt 4: Only if device hardware cannot encode 3840x2160 on either HEVC or H.264, allow closest resolution in HEVC + HDR
        if (attemptResult.isFailure) {
            onProgress(8, "Adaptare rezoluție maximă suportată HEVC HDR+...", "")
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
                capFrameRate30 = true,
                onProgress = onProgress
            )
        }

        // Attempt 5: Last-resort H.264 compatibility fallback
        if (attemptResult.isFailure && state.codecPreset != VideoCodecPreset.AVC_H264) {
            onProgress(10, "Reîncercare cu fallback compatibil H.264...", "")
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
                capFrameRate30 = true,
                onProgress = onProgress
            )
        }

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

    private suspend fun runTransformerAttempt(
        state: VideoEditState,
        sourceUri: Uri,
        outputFile: File,
        overrideVideoMime: String?,
        forceSdrToneMap: Boolean,
        allowFallback: Boolean,
        allowFormatFallback: Boolean,
        enableVbrOverride: Boolean,
        capFrameRate30: Boolean,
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

            val editedItemBuilder = EditedMediaItem.Builder(mediaItemBuilder.build())
                .setRemoveAudio(state.muteOriginalAudio)
                .setEffects(
                    Effects(
                        if (state.muteOriginalAudio) emptyList() else listOf(audioProcessor),
                        videoEffects
                    )
                )
            if (capFrameRate30) {
                editedItemBuilder.setFrameRate(30)
            }
            val mainEditedItem = editedItemBuilder.build()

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

            val targetBitrate = VideoSizeOptimizer.computeEffectiveVideoBitrateBps(state)
            val encoderSettingsBuilder = VideoEncoderSettings.Builder()
                .setBitrate(targetBitrate)
                .setiFrameIntervalSeconds(3f)

            if (enableVbrOverride) {
                encoderSettingsBuilder.setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }

            val encoderFactory = DefaultEncoderFactory.Builder(context)
                .setEnableFallback(allowFallback)
                .setEnableFormatFallback(allowFormatFallback)
                .setRequestedVideoEncoderSettings(encoderSettingsBuilder.build())
                .build()

            val videoMime = overrideVideoMime ?: state.codecPreset.mimeType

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
                            "Codare ${state.resolutionPreset.label} · $activeCodecTag$speedTag$sizeTag...",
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
}
