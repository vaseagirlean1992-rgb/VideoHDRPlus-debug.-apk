package com.example.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultCodec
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
    val isHdr10Bit: Boolean = false,
    val resolutionNote: String = ""
)

private data class TransformerAttemptOutcome(
    val width: Int,
    val height: Int,
    val codecTag: String,
    val isHdr10Bit: Boolean,
    val note: String = ""
)

private data class Probed4kConfig(
    val codecName: String,
    val mimeType: String,
    val isHardware: Boolean,
    val useHdr10: Boolean,
    val width: Int,
    val height: Int,
    val bitrateBps: Int,
    val bitrateMode: Int?,
    val operatingRate: Int?,
    val fps: Int,
    val colorFormat: Int,
    val profile: Int?,
    val level: Int?
) {
    val shortStageTitle: String
        get() {
            val codecLabel = when (mimeType) {
                MimeTypes.VIDEO_H265 -> "HEVC"
                MimeTypes.VIDEO_AV1 -> "AV1"
                MimeTypes.VIDEO_H264 -> "H.264"
                else -> mimeType
            }
            val modeTag = when {
                useHdr10 -> "10-bit HDR"
                isHardware -> "HDR+"
                else -> "CPU HDR+"
            }
            return "Codare 4K UHD (${width}×${height}p) · $codecLabel $modeTag"
        }
}

private data class Probe4kResult(
    val workingConfigs: List<Probed4kConfig>,
    val maxSupportedSummary: String,
    val diagnosticDetails: String
)

@UnstableApi
private class Direct4kEncoderFactory(
    private val context: Context,
    private val audioDelegate: Codec.EncoderFactory,
    private val config: Probed4kConfig
) : Codec.EncoderFactory {

    override fun createForAudioEncoding(
        format: Format,
        logSessionId: android.media.metrics.LogSessionId?
    ): Codec = audioDelegate.createForAudioEncoding(format, logSessionId)

    override fun createForVideoEncoding(
        format: Format,
        logSessionId: android.media.metrics.LogSessionId?
    ): Codec {
        val targetColor = if (config.useHdr10 && ColorInfo.isTransferHdr(format.colorInfo)) {
            format.colorInfo
        } else {
            ColorInfo.SDR_BT709_LIMITED
        }
        val adjustedFormat = format.buildUpon()
            .setSampleMimeType(config.mimeType)
            .setCodecs(null)
            .setMaxInputSize(Format.NO_VALUE)
            .setWidth(config.width)
            .setHeight(config.height)
            .setAverageBitrate(config.bitrateBps)
            .setPeakBitrate(config.bitrateBps)
            .setFrameRate(config.fps.toFloat())
            .setColorInfo(targetColor)
            .build()

        // Use the exact clean MediaFormat keys verified by testMediaCodecConfigureSurface
        val mediaFormat = MediaFormat.createVideoFormat(
            config.mimeType,
            config.width,
            config.height
        ).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, config.colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, config.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, config.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            config.bitrateMode?.let { setInteger(MediaFormat.KEY_BITRATE_MODE, it) }
            config.operatingRate?.let { setInteger(MediaFormat.KEY_OPERATING_RATE, it) }
            if (config.profile != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setInteger(MediaFormat.KEY_PROFILE, config.profile)
            }
            if (config.level != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setInteger(MediaFormat.KEY_LEVEL, config.level)
            }
            MediaFormatUtil.maybeSetColorInfo(this, targetColor)
        }

        return DefaultCodec(
            context,
            adjustedFormat,
            mediaFormat,
            config.codecName,
            false,
            null
        )
    }

    override fun isVideoFormatSupported(format: Format): Boolean = true
    override fun audioNeedsEncoding(): Boolean = audioDelegate.audioNeedsEncoding()
    override fun videoNeedsEncoding(): Boolean = true
}

@UnstableApi
class VideoExportEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeTransformer: Transformer? = null
    @Volatile
    private var activeFfmpegSessionId: Long? = null
    @Volatile
    private var isExportCancelled: Boolean = false

    fun cancelActiveExport() {
        isExportCancelled = true
        activeFfmpegSessionId?.let { sessionId ->
            activeFfmpegSessionId = null
            runCatching { FFmpegKit.cancel(sessionId) }
        }
        mainHandler.post {
            activeTransformer?.cancel()
            activeTransformer = null
        }
    }

    suspend fun exportVideo(
        state: VideoEditState,
        onProgress: (Int, String, String) -> Unit
    ): Result<VideoExportOutput> {
        isExportCancelled = false
        val sourceUri = state.sourceUri
            ?: return Result.failure(IllegalArgumentException("Niciun videoclip selectat."))

        val tempFile = File(context.cacheDir, "export_hdr_${System.currentTimeMillis()}.mp4")
        if (tempFile.exists()) tempFile.delete()

        onProgress(2, "Inițializare pipeline 4K HDR+ & Dolby Atmos...", "")

        val (targetW, targetH) = computeExpectedOutputSize(state)
        val requestedMime = state.codecPreset.mimeType

        // Non-4K presets: standard fast hardware path with fallback.
        if (state.resolutionPreset != VideoResolutionPreset.UHD_4K || targetW <= 0 || targetH <= 0) {
            var res = runDefaultFactoryAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                overrideVideoMime = null,
                forceSdrToneMap = false,
                allowFallback = true,
                allowFormatFallback = false,
                enableVbrOverride = state.highEfficiencyVbr,
                stagePrefix = "Codare ${state.resolutionPreset.label} · ${state.codecPreset.shortTag}",
                onProgress = onProgress
            )
            if (res.isFailure) {
                if (tempFile.exists()) tempFile.delete()
                res = runDefaultFactoryAttempt(
                    state = state,
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    overrideVideoMime = MimeTypes.VIDEO_H264,
                    forceSdrToneMap = true,
                    allowFallback = true,
                    allowFormatFallback = true,
                    enableVbrOverride = false,
                    stagePrefix = "Codare compatibilă · H.264",
                    onProgress = onProgress
                )
            }
            return finalizeExport(state, tempFile, res, onProgress)
        }

        // === STRICT 4K (3840x2160 / 2160x3840) DIRECT MEDIA-CODEC PROBE + EXPORT ===
        val rawTargetBitrate = VideoSizeOptimizer.computeEffectiveVideoBitrateBps(state)
        val probe = withContext(Dispatchers.Default) {
            probeWorking4kEncoders(
                reqW = targetW,
                reqH = targetH,
                requestedMime = requestedMime,
                wantHdr10 = state.hdrExportMode == HdrExportMode.KEEP_HDR,
                rawBitrateBps = rawTargetBitrate
            )
        }

        var attemptResult: Result<TransformerAttemptOutcome> =
            Result.failure(IllegalStateException("Niciun encoder 4K compatibil detectat."))
        var last4kRuntimeError = ""

        // Try each verified working 4K MediaCodec configuration (Hardware -> 8-bit GPU HDR+ -> H.264/AV1 HW -> Software 4K)
        for (config in probe.workingConfigs) {
            onProgress(4, "${config.shortStageTitle}...", "")
            if (tempFile.exists()) tempFile.delete()
            val audioDelegate = DefaultEncoderFactory.Builder(context).build()
            val directFactory = Direct4kEncoderFactory(context, audioDelegate, config)
            attemptResult = runTransformerWithFactory(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                videoMime = config.mimeType,
                forceSdrToneMap = !config.useHdr10,
                encoderFactory = directFactory,
                stagePrefix = config.shortStageTitle,
                successNote = if (!config.isHardware) "Codare 4K UHD Software (${config.codecName})" else "",
                onProgress = onProgress
            )
            if (attemptResult.isSuccess) break
            val err = attemptResult.exceptionOrNull()
            last4kRuntimeError = "${config.codecName}: ${err?.cause?.message ?: err?.message ?: "eroare"}"
        }

        // === HYBRID 4K UHD PIPELINE (GPU HDR+ + Dolby Atmos Master -> FFmpeg 4K UHD Software Encode) ===
        // Triggered automatically on chipsets whose MediaCodec HW/SW caps below 3840x2160 (e.g. 2560x1440 MediaTek).
        if (attemptResult.isFailure && !isExportCancelled) {
            val masterFile = File(context.cacheDir, "master_qhd_${System.currentTimeMillis()}.mp4")
            if (masterFile.exists()) masterFile.delete()
            val intermediateBitrate = maxOf(rawTargetBitrate, 22_000_000)

            onProgress(4, "Pasul 1/2: Randare GPU HDR+ & Dolby Atmos...", "")
            val masterRes = runDefaultFactoryAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = masterFile,
                overrideVideoMime = null,
                forceSdrToneMap = false,
                allowFallback = true,
                allowFormatFallback = true,
                enableVbrOverride = state.highEfficiencyVbr,
                overrideBitrateBps = intermediateBitrate,
                stagePrefix = "Pas 1/2 GPU HDR+",
                onProgress = { pct, stage, eta ->
                    val scaledPct = (4 + (pct * 32) / 100).coerceIn(4, 36)
                    onProgress(scaledPct, stage, eta)
                }
            ).let { firstPass ->
                if (firstPass.isSuccess) {
                    firstPass
                } else {
                    if (masterFile.exists()) masterFile.delete()
                    runDefaultFactoryAttempt(
                        state = state,
                        sourceUri = sourceUri,
                        outputFile = masterFile,
                        overrideVideoMime = MimeTypes.VIDEO_H264,
                        forceSdrToneMap = true,
                        allowFallback = true,
                        allowFormatFallback = true,
                        enableVbrOverride = false,
                        overrideBitrateBps = intermediateBitrate,
                        stagePrefix = "Pas 1/2 GPU HDR+",
                        onProgress = { pct, stage, eta ->
                            val scaledPct = (4 + (pct * 32) / 100).coerceIn(4, 36)
                            onProgress(scaledPct, stage, eta)
                        }
                    )
                }
            }

            if (masterRes.isSuccess && !isExportCancelled && masterFile.exists() && masterFile.length() > 1024L) {
                val masterTrack = withContext(Dispatchers.IO) { inspectMp4VideoTrack(masterFile) }
                val masterDurationMs = masterTrack?.durationMs?.takeIf { it > 0L }
                    ?: (VideoSizeOptimizer.effectiveDurationSeconds(state) * 1000.0).toLong().coerceAtLeast(1000L)
                val ffmpegBitrateBps = if (state.fileSizeTargetPreset == FileSizeTargetPreset.UNLIMITED) {
                    maxOf(rawTargetBitrate, 12_000_000)
                } else {
                    rawTargetBitrate
                }
                val preferHevcSw = state.codecPreset == VideoCodecPreset.HEVC_H265 && masterDurationMs <= 15_000L
                val sharpen = !state.fastTurboExport && state.detailSharpness > 0.05f

                onProgress(38, "Pasul 2/2: Masterizare 4K UHD (${targetW}×${targetH}p)...", "")
                if (tempFile.exists()) tempFile.delete()

                var ffmpegRes = runFfmpeg4kUpscale(
                    inputFile = masterFile,
                    outputFile = tempFile,
                    targetW = targetW,
                    targetH = targetH,
                    bitrateBps = ffmpegBitrateBps,
                    durationMs = masterDurationMs,
                    useHevc = preferHevcSw,
                    useHdr10 = preferHevcSw && (masterTrack?.isHdr10Bit == true),
                    sharpen = sharpen,
                    stagePrefix = "Pas 2/2 Codare 4K UHD (${targetW}×${targetH}p)",
                    onProgress = onProgress
                )

                if (ffmpegRes.isFailure && preferHevcSw && !isExportCancelled) {
                    if (tempFile.exists()) tempFile.delete()
                    ffmpegRes = runFfmpeg4kUpscale(
                        inputFile = masterFile,
                        outputFile = tempFile,
                        targetW = targetW,
                        targetH = targetH,
                        bitrateBps = ffmpegBitrateBps,
                        durationMs = masterDurationMs,
                        useHevc = false,
                        useHdr10 = false,
                        sharpen = sharpen,
                        stagePrefix = "Pas 2/2 Codare 4K UHD (${targetW}×${targetH}p)",
                        onProgress = onProgress
                    )
                }

                masterFile.delete()

                if (ffmpegRes.isSuccess && tempFile.exists() && tempFile.length() > 1024L) {
                    val finalTrack = withContext(Dispatchers.IO) { inspectMp4VideoTrack(tempFile) }
                    val finalW = finalTrack?.width?.takeIf { it > 0 } ?: targetW
                    val finalH = finalTrack?.height?.takeIf { it > 0 } ?: targetH
                    val finalCodec = finalTrack?.codecTag ?: if (preferHevcSw) "HEVC" else "H.264"
                    val finalHdr10 = finalTrack?.isHdr10Bit ?: false
                    attemptResult = Result.success(
                        TransformerAttemptOutcome(
                            width = finalW,
                            height = finalH,
                            codecTag = finalCodec,
                            isHdr10Bit = finalHdr10,
                            note = "Export 4K UHD hibrid (GPU HDR+ + Motor 4K Software · codec HW telefon limitat la ${probe.maxSupportedSummary})"
                        )
                    )
                } else {
                    val ffErr = ffmpegRes.exceptionOrNull()?.message.orEmpty()
                    if (ffErr.isNotBlank()) {
                        last4kRuntimeError = if (last4kRuntimeError.isBlank()) ffErr else "$last4kRuntimeError | FFmpeg: $ffErr"
                    }
                }
            } else {
                masterFile.delete()
            }
        }

        // Last-resort fallback ONLY if both MediaCodec 4K and FFmpeg 4K failed (never after user cancel)
        if (attemptResult.isFailure && !isExportCancelled) {
            val fallbackDiagnostic = buildString {
                append("Limită codec telefon: ${probe.diagnosticDetails}")
                if (last4kRuntimeError.isNotBlank()) {
                    append(" | 4K: $last4kRuntimeError")
                }
            }
            onProgress(8, "Limită codec (${probe.maxSupportedSummary}) · Adaptare HEVC HDR+...", "")
            if (tempFile.exists()) tempFile.delete()
            attemptResult = runDefaultFactoryAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                overrideVideoMime = null,
                forceSdrToneMap = false,
                allowFallback = true,
                allowFormatFallback = true,
                enableVbrOverride = false,
                stagePrefix = "Adaptare maximă telefon · ${state.codecPreset.shortTag}",
                successNote = fallbackDiagnostic,
                onProgress = onProgress
            )
        }

        if (attemptResult.isFailure && !isExportCancelled && requestedMime != MimeTypes.VIDEO_H264) {
            val fallbackDiagnostic = buildString {
                append("Limită codec telefon: ${probe.diagnosticDetails}")
                if (last4kRuntimeError.isNotBlank()) {
                    append(" | 4K: $last4kRuntimeError")
                }
            }
            onProgress(10, "Fallback compatibil H.264...", "")
            if (tempFile.exists()) tempFile.delete()
            attemptResult = runDefaultFactoryAttempt(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                overrideVideoMime = MimeTypes.VIDEO_H264,
                forceSdrToneMap = true,
                allowFallback = true,
                allowFormatFallback = true,
                enableVbrOverride = false,
                stagePrefix = "Codare compatibilă · H.264",
                successNote = fallbackDiagnostic,
                onProgress = onProgress
            )
        }

        return finalizeExport(state, tempFile, attemptResult, onProgress)
    }

    private fun probeWorking4kEncoders(
        reqW: Int,
        reqH: Int,
        requestedMime: String,
        wantHdr10: Boolean,
        rawBitrateBps: Int
    ): Probe4kResult {
        val working = mutableListOf<Probed4kConfig>()
        var bestMaxArea = 0
        var bestMaxLabel = "2560×1440"
        val capsSummaryParts = mutableListOf<String>()
        var lastProbeFailure = ""

        val mimeOrder = buildList {
            add(requestedMime)
            if (requestedMime != MimeTypes.VIDEO_H265) add(MimeTypes.VIDEO_H265)
            if (requestedMime != MimeTypes.VIDEO_H264) add(MimeTypes.VIDEO_H264)
            if (requestedMime != MimeTypes.VIDEO_AV1) add(MimeTypes.VIDEO_AV1)
        }.distinct()

        data class BucketKey(val mime: String, val isHw: Boolean, val useHdr: Boolean)
        val buckets = buildList {
            // 1. Hardware requested codec + requested HDR
            if (wantHdr10) add(BucketKey(requestedMime, isHw = true, useHdr = true))
            // 2. Hardware requested codec in 8-bit + HDR+ GPU shader
            add(BucketKey(requestedMime, isHw = true, useHdr = false))
            // 3. Hardware alternate codecs (HEVC / H.264 / AV1) in 8-bit
            mimeOrder.filter { it != requestedMime }.forEach { mime ->
                add(BucketKey(mime, isHw = true, useHdr = false))
            }
            // 4. Software Codec2 (c2.android.hevc.encoder / avc / av1) for devices whose HW caps at 2K
            mimeOrder.forEach { mime ->
                add(BucketKey(mime, isHw = false, useHdr = false))
            }
        }

        val allDeviceCodecs = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            .filter { info ->
                info.isEncoder && (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !info.isAlias)
            }

        val encodersByMime = mimeOrder.associateWith { mime ->
            val media3List = EncoderUtil.getSupportedEncoders(mime)
                .filter { info -> Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !info.isAlias }
            val extraList = allDeviceCodecs.filter { info ->
                info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }
            (media3List + extraList).distinctBy { it.name }
        }

        // Record true device codec max resolution for diagnostic transparency
        encodersByMime.forEach { (mime, list) ->
            list.forEach { info ->
                runCatching {
                    val vc = info.getCapabilitiesForType(mime).videoCapabilities ?: return@runCatching
                    val (maxW, maxH) = when {
                        vc.isSizeSupported(3840, 2160) -> 3840 to 2160
                        vc.isSizeSupported(2560, 1440) -> 2560 to 1440
                        vc.isSizeSupported(1920, 1080) -> 1920 to 1080
                        vc.isSizeSupported(1280, 720) -> 1280 to 720
                        else -> {
                            val w = vc.supportedWidths.upper
                            val h = vc.getSupportedHeightsFor(w).upper
                            w to h
                        }
                    }
                    val hwTag = if (EncoderUtil.isHardwareAccelerated(info, mime)) "HW" else "SW"
                    val shortMime = when (mime) {
                        MimeTypes.VIDEO_H265 -> "HEVC"
                        MimeTypes.VIDEO_H264 -> "H264"
                        MimeTypes.VIDEO_AV1 -> "AV1"
                        else -> mime
                    }
                    capsSummaryParts.add("$shortMime($hwTag):${maxW}×${maxH}")
                    if (maxW * maxH > bestMaxArea) {
                        bestMaxArea = maxW * maxH
                        bestMaxLabel = "${maxW}×${maxH}"
                    }
                }
            }
        }

        val bucketFailures = mutableListOf<String>()
        for (bucket in buckets) {
            val allForMime = encodersByMime[bucket.mime].orEmpty()
            val candidates = if (bucket.isHw) {
                allForMime.filter { EncoderUtil.isHardwareAccelerated(it, bucket.mime) }
            } else {
                allForMime
                    .filterNot { EncoderUtil.isHardwareAccelerated(it, bucket.mime) }
                    .sortedBy { info ->
                        when {
                            info.name.startsWith("c2.android.", ignoreCase = true) -> 0
                            info.name.startsWith("c2.", ignoreCase = true) -> 1
                            else -> 2
                        }
                    }
            }

            // Prefer encoders claiming 4K support first, then also directly test conservative encoders
            val ordered = (
                candidates.filter { EncoderUtil.isSizeSupported(it, bucket.mime, reqW, reqH) } +
                    candidates.filterNot { EncoderUtil.isSizeSupported(it, bucket.mime, reqW, reqH) }
                ).distinctBy { it.name }

            for (info in ordered) {
                val (probed, failReason) = tryProbeCodecFor4k(
                    info = info,
                    mime = bucket.mime,
                    isHw = bucket.isHw,
                    useHdr10 = bucket.useHdr,
                    reqW = reqW,
                    reqH = reqH,
                    rawBitrateBps = rawBitrateBps
                )
                if (probed != null) {
                    working.add(probed)
                    break // 1 verified config per bucket is enough, keep backup buckets in list
                } else if (failReason.isNotBlank() && bucketFailures.size < 3 && !bucket.useHdr) {
                    bucketFailures.add(failReason)
                } else if (failReason.isNotBlank() && lastProbeFailure.isBlank()) {
                    lastProbeFailure = failReason
                }
            }
        }

        val failureSummary = bucketFailures.joinToString("; ").ifBlank { lastProbeFailure }
        val details = buildString {
            append(capsSummaryParts.distinct().joinToString(", ").ifBlank { bestMaxLabel })
            if (working.isEmpty() && failureSummary.isNotBlank()) {
                append(" · Respins 4K ($failureSummary)")
            }
        }

        return Probe4kResult(
            workingConfigs = working,
            maxSupportedSummary = bestMaxLabel,
            diagnosticDetails = details
        )
    }

    private fun tryProbeCodecFor4k(
        info: MediaCodecInfo,
        mime: String,
        isHw: Boolean,
        useHdr10: Boolean,
        reqW: Int,
        reqH: Int,
        rawBitrateBps: Int
    ): Pair<Probed4kConfig?, String> {
        if (useHdr10 && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return null to "${info.name}: HDR10 necesitǎ Android 13+"
        }

        val colorFormat = if (useHdr10 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val supportedColors = EncoderUtil.getSupportedColorFormats(info, mime)
            if (!supportedColors.contains(0x7F00AAA0)) {
                return null to "${info.name}: fără format 10-bit Surface"
            }
            0x7F00AAA0 // COLOR_Format32bitABGR2101010
        } else {
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        }

        val hdrProfile = if (useHdr10) {
            EncoderUtil.getCodecProfilesForHdrFormat(mime, androidx.media3.common.C.COLOR_TRANSFER_ST2084)
                .firstOrNull()
        } else {
            null
        }

        val profileLevelOptions: List<Pair<Int?, Int?>> = if (useHdr10) {
            listOf(hdrProfile to null)
        } else {
            when (mime) {
                MimeTypes.VIDEO_H265 -> listOf(
                    null to null,
                    MediaCodecInfo.CodecProfileLevel.HEVCProfileMain to
                        MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel51
                )
                MimeTypes.VIDEO_H264 -> listOf(
                    null to null,
                    MediaCodecInfo.CodecProfileLevel.AVCProfileHigh to
                        MediaCodecInfo.CodecProfileLevel.AVCLevel51
                )
                else -> listOf(null to null)
            }
        }

        val bitrateRange = runCatching { EncoderUtil.getSupportedBitrateRange(info, mime) }.getOrNull()
        val bitrateCandidates = listOf(rawBitrateBps, maxOf(rawBitrateBps, 16_000_000))
            .map { b -> bitrateRange?.clamp(b) ?: b }
            .distinct()

        val bitrateModeCandidates = listOf(
            null,
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
        )
        val fpsCandidates = listOf(30, 24)
        var firstError = ""

        for ((prof, lvl) in profileLevelOptions) {
            for (bitrate in bitrateCandidates) {
                for (bMode in bitrateModeCandidates) {
                    for (fps in fpsCandidates) {
                        val err = testMediaCodecConfigureSurface(
                            codecName = info.name,
                            mime = mime,
                            width = reqW,
                            height = reqH,
                            bitrate = bitrate,
                            bitrateMode = bMode,
                            operatingRate = null,
                            fps = fps,
                            colorFormat = colorFormat,
                            profile = prof,
                            level = lvl
                        )
                        if (err == null) {
                            return Probed4kConfig(
                                codecName = info.name,
                                mimeType = mime,
                                isHardware = isHw,
                                useHdr10 = useHdr10,
                                width = reqW,
                                height = reqH,
                                bitrateBps = bitrate,
                                bitrateMode = bMode,
                                operatingRate = null,
                                fps = fps,
                                colorFormat = colorFormat,
                                profile = prof,
                                level = lvl
                            ) to ""
                        } else if (firstError.isBlank()) {
                            firstError = "${info.name}: $err"
                        }
                    }
                }
            }
        }
        return null to firstError
    }

    private fun testMediaCodecConfigureSurface(
        codecName: String,
        mime: String,
        width: Int,
        height: Int,
        bitrate: Int,
        bitrateMode: Int?,
        operatingRate: Int?,
        fps: Int,
        colorFormat: Int,
        profile: Int?,
        level: Int?
    ): String? {
        var codec: MediaCodec? = null
        return try {
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                bitrateMode?.let { setInteger(MediaFormat.KEY_BITRATE_MODE, it) }
                operatingRate?.let { setInteger(MediaFormat.KEY_OPERATING_RATE, it) }
                if (profile != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    setInteger(MediaFormat.KEY_PROFILE, profile)
                }
                if (level != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    setInteger(MediaFormat.KEY_LEVEL, level)
                }
            }
            codec = MediaCodec.createByCodecName(codecName)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            surface.release()
            null
        } catch (t: Throwable) {
            t.javaClass.simpleName + (t.message?.let { ": $it" } ?: "")
        } finally {
            runCatching { codec?.release() }
        }
    }

    private suspend fun runFfmpeg4kUpscale(
        inputFile: File,
        outputFile: File,
        targetW: Int,
        targetH: Int,
        bitrateBps: Int,
        durationMs: Long,
        useHevc: Boolean,
        useHdr10: Boolean,
        sharpen: Boolean,
        stagePrefix: String,
        onProgress: (Int, String, String) -> Unit
    ): Result<Unit> = suspendCancellableCoroutine { continuation ->
        val args = buildFfmpeg4kCommandArgs(
            inputPath = inputFile.absolutePath,
            outputPath = outputFile.absolutePath,
            targetW = targetW,
            targetH = targetH,
            bitrateBps = bitrateBps,
            useHevc = useHevc,
            useHdr10 = useHdr10,
            sharpen = sharpen
        )
        val startMs = SystemClock.elapsedRealtime()
        val session = FFmpegKit.executeWithArgumentsAsync(
            args,
            { completedSession ->
                activeFfmpegSessionId = null
                if (continuation.isActive) {
                    if (ReturnCode.isSuccess(completedSession.returnCode) &&
                        outputFile.exists() &&
                        outputFile.length() > 1024L
                    ) {
                        continuation.resume(Result.success(Unit))
                    } else {
                        val tail = completedSession.allLogsAsString
                            ?.lineSequence()
                            ?.map { it.trim() }
                            ?.filter { it.isNotBlank() }
                            ?.toList()
                            ?.takeLast(3)
                            ?.joinToString(" | ")
                            ?: "Cod FFmpeg: ${completedSession.returnCode}"
                        continuation.resume(Result.failure(IllegalStateException(tail)))
                    }
                }
            },
            null,
            { stats ->
                val timeMs = stats.time.toDouble()
                if (durationMs > 0L && timeMs > 0.0) {
                    val fraction = (timeMs / durationMs.toDouble()).coerceIn(0.0, 1.0)
                    val pct = (38 + (fraction * 58).toInt()).coerceIn(38, 96)
                    val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1000L)
                    val etaText = if (fraction >= 0.02) {
                        val remMs = ((elapsedMs * (1.0 - fraction)) / fraction).toLong().coerceAtLeast(1000L)
                        formatEta(remMs)
                    } else {
                        "Estimare timp..."
                    }
                    onProgress(pct, "$stagePrefix...", etaText)
                }
            }
        )
        activeFfmpegSessionId = session.sessionId
        continuation.invokeOnCancellation {
            activeFfmpegSessionId = null
            runCatching { FFmpegKit.cancel(session.sessionId) }
        }
    }

    private data class Mp4TrackInfo(
        val width: Int,
        val height: Int,
        val codecTag: String,
        val isHdr10Bit: Boolean,
        val durationMs: Long
    )

    private fun inspectMp4VideoTrack(file: File): Mp4TrackInfo? {
        var width = 0
        var height = 0
        var codecTag = "HEVC"
        var isHdr10 = false
        var durationMs = 0L
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    val rawW = if (fmt.containsKey(MediaFormat.KEY_WIDTH)) fmt.getInteger(MediaFormat.KEY_WIDTH) else 0
                    val rawH = if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) fmt.getInteger(MediaFormat.KEY_HEIGHT) else 0
                    val rot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && fmt.containsKey(MediaFormat.KEY_ROTATION)) {
                        fmt.getInteger(MediaFormat.KEY_ROTATION)
                    } else {
                        0
                    }
                    if (rot == 90 || rot == 270) {
                        width = rawH
                        height = rawW
                    } else {
                        width = rawW
                        height = rawH
                    }
                    codecTag = when {
                        mime.contains("hevc", ignoreCase = true) || mime.contains("h265", ignoreCase = true) -> "HEVC"
                        mime.contains("av01", ignoreCase = true) -> "AV1"
                        mime.contains("avc", ignoreCase = true) -> "H.264"
                        else -> mime.substringAfter('/').uppercase()
                    }
                    val transfer = if (fmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                        fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
                    } else {
                        -1
                    }
                    isHdr10 = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { extractor.release() }
        }
        if (durationMs <= 0L) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } catch (_: Exception) {
            } finally {
                runCatching { mmr.release() }
            }
        }
        return if (width > 0 && height > 0) Mp4TrackInfo(width, height, codecTag, isHdr10, durationMs) else null
    }

    private suspend fun runDefaultFactoryAttempt(
        state: VideoEditState,
        sourceUri: Uri,
        outputFile: File,
        overrideVideoMime: String?,
        forceSdrToneMap: Boolean,
        allowFallback: Boolean,
        allowFormatFallback: Boolean,
        enableVbrOverride: Boolean,
        overrideBitrateBps: Int? = null,
        stagePrefix: String,
        successNote: String = "",
        onProgress: (Int, String, String) -> Unit
    ): Result<TransformerAttemptOutcome> {
        val videoMime = overrideVideoMime ?: state.codecPreset.mimeType
        val targetBitrate = overrideBitrateBps ?: VideoSizeOptimizer.computeEffectiveVideoBitrateBps(state)
        val encoderSettingsBuilder = VideoEncoderSettings.Builder()
            .setBitrate(targetBitrate)
            .setiFrameIntervalSeconds(1f)
            .setEncoderPerformanceParameters(
                VideoEncoderSettings.RATE_UNSET,
                VideoEncoderSettings.RATE_UNSET
            )

        if (enableVbrOverride) {
            encoderSettingsBuilder.setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        }

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setVideoEncoderSelector(EncoderSelector.DEFAULT)
            .setEnableFallback(allowFallback)
            .setEnableFormatFallback(allowFormatFallback)
            .setRequestedVideoEncoderSettings(encoderSettingsBuilder.build())
            .build()

        return runTransformerWithFactory(
            state = state,
            sourceUri = sourceUri,
            outputFile = outputFile,
            videoMime = videoMime,
            forceSdrToneMap = forceSdrToneMap,
            encoderFactory = encoderFactory,
            stagePrefix = stagePrefix,
            successNote = successNote,
            onProgress = onProgress
        )
    }

    private suspend fun runTransformerWithFactory(
        state: VideoEditState,
        sourceUri: Uri,
        outputFile: File,
        videoMime: String,
        forceSdrToneMap: Boolean,
        encoderFactory: Codec.EncoderFactory,
        stagePrefix: String,
        successNote: String = "",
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
                                        isHdr10Bit = isHdrOut,
                                        note = successNote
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
                            isHdr10Bit = outcome.isHdr10Bit,
                            resolutionNote = outcome.note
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

        fun buildFfmpeg4kCommandArgs(
            inputPath: String,
            outputPath: String,
            targetW: Int,
            targetH: Int,
            bitrateBps: Int,
            useHevc: Boolean,
            useHdr10: Boolean,
            sharpen: Boolean
        ): Array<String> {
            val safeBitrate = bitrateBps.coerceIn(2_000_000, 45_000_000)
            val maxRate = (safeBitrate * 1.35).toLong()
            val bufSize = safeBitrate * 2L
            val filterChain = buildString {
                append("scale=${targetW}:${targetH}:force_original_aspect_ratio=decrease:flags=lanczos")
                append(",scale=trunc(iw/2)*2:trunc(ih/2)*2")
                if (sharpen) {
                    append(",unsharp=3:3:0.30:3:3:0.0")
                }
                append(",setsar=1")
            }

            return buildList {
                add("-y")
                add("-i")
                add(inputPath)
                add("-map")
                add("0:v:0")
                add("-map")
                add("0:a?")
                add("-vf")
                add(filterChain)
                if (useHevc) {
                    add("-c:v")
                    add("libx265")
                    add("-preset")
                    add("ultrafast")
                    add("-tag:v")
                    add("hvc1")
                    add("-pix_fmt")
                    add(if (useHdr10) "yuv420p10le" else "yuv420p")
                    add("-x265-params")
                    add(
                        if (useHdr10) {
                            "log-level=error:hdr-opt=1:repeat-headers=1:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc"
                        } else {
                            "log-level=error"
                        }
                    )
                } else {
                    add("-c:v")
                    add("libx264")
                    add("-preset")
                    add("ultrafast")
                    add("-pix_fmt")
                    add("yuv420p")
                }
                add("-b:v")
                add(safeBitrate.toString())
                add("-maxrate")
                add(maxRate.toString())
                add("-bufsize")
                add(bufSize.toString())
                add("-g")
                add("48")
                add("-c:a")
                add("copy")
                add("-movflags")
                add("+faststart")
                add("-threads")
                add("0")
                add(outputPath)
            }.toTypedArray()
        }
    }
}
