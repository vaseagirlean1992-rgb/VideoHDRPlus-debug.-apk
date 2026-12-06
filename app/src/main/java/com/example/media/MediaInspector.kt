package com.example.media

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.Display
import com.example.model.DeviceCapabilities
import com.example.model.HdrProfile
import com.example.model.InspectedMediaInfo
import com.example.model.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MediaInspector {

    suspend fun queryDeviceCapabilities(context: Context): DeviceCapabilities = withContext(Dispatchers.Default) {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        var supports4kHevc = false
        var supportsHdr10 = false
        var supportsAv1 = false
        var maxHwW = 0
        var maxHwH = 0

        for (info in codecs) {
            if (!info.isEncoder) continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias) continue
            val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                    !info.name.startsWith("c2.android.", ignoreCase = true)
            }
            for (type in info.supportedTypes) {
                if (!type.startsWith("video/", ignoreCase = true)) continue
                val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull() ?: continue
                val videoCaps = caps.videoCapabilities
                if (isHw && videoCaps != null) {
                    val (w, h) = when {
                        videoCaps.isSizeSupported(3840, 2160) -> 3840 to 2160
                        videoCaps.isSizeSupported(2560, 1440) -> 2560 to 1440
                        videoCaps.isSizeSupported(1920, 1080) -> 1920 to 1080
                        videoCaps.isSizeSupported(1280, 720) -> 1280 to 720
                        else -> {
                            val uw = videoCaps.supportedWidths.upper
                            val uh = videoCaps.getSupportedHeightsFor(uw).upper
                            uw to uh
                        }
                    }
                    if (w * h > maxHwW * maxHwH) {
                        maxHwW = w
                        maxHwH = h
                    }
                }
                if (type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)) {
                    if (videoCaps != null && videoCaps.isSizeSupported(3840, 2160)) {
                        supports4kHevc = true
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        val has10BitProfile = caps.profileLevels.any {
                            it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                                it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                    it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                        }
                        if (has10BitProfile) supportsHdr10 = true
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    type.equals(MediaFormat.MIMETYPE_VIDEO_AV1, ignoreCase = true)
                ) {
                    supportsAv1 = true
                }
            }
        }

        var spatialAvailable = false
        var spatialEnabled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val spatializer = audioManager?.spatializer
            if (spatializer != null) {
                spatialAvailable = spatializer.immersiveAudioLevel != android.media.Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE
                spatialEnabled = spatializer.isEnabled && spatializer.isAvailable
            }
        }

        var hdrDisplay = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            hdrDisplay = display?.isHdr ?: false
        }

        DeviceCapabilities(
            supports4kHevcEncode = supports4kHevc,
            supportsHdr10Encode = supportsHdr10,
            supportsAv1Encode = supportsAv1,
            supportsUltraHdrGainmap = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            spatialAudioAvailable = spatialAvailable,
            spatialAudioEnabled = spatialEnabled,
            hdrDisplaySupported = hdrDisplay,
            maxHardwareVideoWidth = if (maxHwW > 0) maxHwW else 1920,
            maxHardwareVideoHeight = if (maxHwH > 0) maxHwH else 1080
        )
    }

    suspend fun inspectUri(context: Context, uri: Uri): InspectedMediaInfo = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mimeType = resolver.getType(uri) ?: guessMimeFromPath(uri.toString())
        var displayName = uri.lastPathSegment ?: "media"
        var fileSize = 0L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: displayName
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileSize = cursor.getLong(sizeIdx)
            }
        }

        val kind = when {
            mimeType.startsWith("image/") -> MediaKind.PHOTO
            mimeType.startsWith("audio/") -> MediaKind.AUDIO
            else -> MediaKind.VIDEO
        }

        if (kind == MediaKind.PHOTO) {
            return@withContext inspectPhoto(context, uri, displayName, mimeType, fileSize)
        }

        var width = 0
        var height = 0
        var durationMs = 0L
        var frameRate = 0f
        var videoCodec = "-"
        var colorStandardLabel = "BT.709 SDR"
        var bitDepthLabel = "8-bit"
        var hdrProfile = HdrProfile.SDR_BT709
        var audioCodec = "-"
        var audioChannels = 0
        var audioSampleRate = 0
        var audioBitrateBps = 0
        var isDolby = false

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (trackMime.startsWith("video/") && width == 0) {
                    val rawW = format.getIntegerOrDefault(MediaFormat.KEY_WIDTH, 0)
                    val rawH = format.getIntegerOrDefault(MediaFormat.KEY_HEIGHT, 0)
                    val rot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        format.getIntegerOrDefault(MediaFormat.KEY_ROTATION, 0)
                    } else 0
                    if (rot == 90 || rot == 270) {
                        width = rawH
                        height = rawW
                    } else {
                        width = rawW
                        height = rawH
                    }
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        frameRate = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                            .getOrElse { runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0f) }
                    }
                    videoCodec = prettyCodecName(trackMime)

                    val colorStd = format.getIntegerOrDefault(MediaFormat.KEY_COLOR_STANDARD, -1)
                    val colorTransfer = format.getIntegerOrDefault(MediaFormat.KEY_COLOR_TRANSFER, -1)
                    when {
                        trackMime.contains("dolby-vision", ignoreCase = true) -> {
                            hdrProfile = HdrProfile.DOLBY_VISION
                            colorStandardLabel = "Dolby Vision BT.2020"
                            bitDepthLabel = "10/12-bit"
                        }
                        colorTransfer == MediaFormat.COLOR_TRANSFER_ST2084 -> {
                            hdrProfile = HdrProfile.HDR10_PQ
                            colorStandardLabel = if (colorStd == MediaFormat.COLOR_STANDARD_BT2020) "BT.2020 PQ" else "HDR10 PQ"
                            bitDepthLabel = "10-bit"
                        }
                        colorTransfer == MediaFormat.COLOR_TRANSFER_HLG -> {
                            hdrProfile = HdrProfile.HLG_BT2020
                            colorStandardLabel = "BT.2020 HLG"
                            bitDepthLabel = "10-bit"
                        }
                        colorStd == MediaFormat.COLOR_STANDARD_BT2020 -> {
                            hdrProfile = HdrProfile.HDR10_PQ
                            colorStandardLabel = "BT.2020 Wide Gamut"
                            bitDepthLabel = "10-bit"
                        }
                    }
                } else if (trackMime.startsWith("audio/") && audioChannels == 0) {
                    audioCodec = prettyCodecName(trackMime)
                    audioChannels = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
                    audioSampleRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 48000)
                    audioBitrateBps = format.getIntegerOrDefault(MediaFormat.KEY_BIT_RATE, 0)
                    if (durationMs == 0L && format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    isDolby = trackMime.contains("eac3-joc", ignoreCase = true) ||
                        trackMime.contains("ac3", ignoreCase = true) ||
                        trackMime.contains("ac4", ignoreCase = true) ||
                        audioChannels > 2
                }
            }
        } catch (_: Exception) {
            // Fallback to MediaMetadataRetriever below
        } finally {
            runCatching { extractor.release() }
        }

        if (kind == MediaKind.VIDEO && (width == 0 || durationMs == 0L)) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(context, uri)
                if (width == 0) {
                    val rawW = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val rawH = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rot == 90 || rot == 270) {
                        width = rawH
                        height = rawW
                    } else {
                        width = rawW
                        height = rawH
                    }
                }
                if (durationMs == 0L) {
                    durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                }
            } catch (_: Exception) {
            } finally {
                runCatching { mmr.release() }
            }
        }

        if (kind == MediaKind.AUDIO && durationMs == 0L) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(context, uri)
                durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (audioBitrateBps == 0) {
                    audioBitrateBps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
                }
            } catch (_: Exception) {
            } finally {
                runCatching { mmr.release() }
            }
        }

        if (audioBitrateBps <= 0 && kind == MediaKind.AUDIO && fileSize > 0L && durationMs > 500L) {
            audioBitrateBps = ((fileSize * 8000L) / durationMs).toInt()
        }

        val container = mimeType.substringAfter('/', "mp4").uppercase()
        InspectedMediaInfo(
            uri = uri,
            displayName = displayName,
            mimeType = mimeType,
            containerFormat = container,
            fileSizeBytes = fileSize,
            mediaKind = kind,
            width = width,
            height = height,
            durationMs = durationMs,
            frameRate = frameRate,
            videoCodec = videoCodec,
            hdrProfile = hdrProfile,
            colorStandardLabel = colorStandardLabel,
            bitDepthLabel = bitDepthLabel,
            audioCodec = audioCodec,
            audioChannels = audioChannels,
            audioSampleRateHz = audioSampleRate,
            audioBitrateBps = audioBitrateBps,
            isDolbyAtmosOrMultiChannel = isDolby,
            hasUltraHdrGainmap = false
        )
    }

    private fun inspectPhoto(
        context: Context,
        uri: Uri,
        displayName: String,
        mimeType: String,
        fileSize: Long
    ): InspectedMediaInfo {
        var width = 0
        var height = 0
        var hasGainmap = false

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
            width = bounds.outWidth
            height = bounds.outHeight
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.setTargetSampleSize(4)
                }
                hasGainmap = decoded.hasGainmap()
                decoded.recycle()
            }
        }

        val container = mimeType.substringAfter('/', "jpeg").uppercase()
        return InspectedMediaInfo(
            uri = uri,
            displayName = displayName,
            mimeType = mimeType,
            containerFormat = container,
            fileSizeBytes = fileSize,
            mediaKind = MediaKind.PHOTO,
            width = width,
            height = height,
            durationMs = 0L,
            frameRate = 0f,
            videoCodec = container,
            hdrProfile = if (hasGainmap) HdrProfile.ULTRA_HDR_GAINMAP else HdrProfile.SDR_BT709,
            colorStandardLabel = if (hasGainmap) "Display P3 / Ultra HDR Gainmap" else "sRGB / Display P3",
            bitDepthLabel = if (hasGainmap) "10-bit Gainmap" else "8-bit",
            audioCodec = "-",
            audioChannels = 0,
            audioSampleRateHz = 0,
            isDolbyAtmosOrMultiChannel = false,
            hasUltraHdrGainmap = hasGainmap
        )
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int {
        return if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(default) else default
    }

    private fun prettyCodecName(mime: String): String = when {
        mime.contains("hevc", ignoreCase = true) || mime.contains("h265", ignoreCase = true) -> "HEVC (H.265)"
        mime.contains("avc", ignoreCase = true) -> "AVC (H.264)"
        mime.contains("av01", ignoreCase = true) -> "AV1"
        mime.contains("vp9", ignoreCase = true) -> "VP9"
        mime.contains("dolby-vision", ignoreCase = true) -> "Dolby Vision"
        mime.contains("eac3-joc", ignoreCase = true) -> "Dolby Digital Plus Atmos (E-AC-3 JOC)"
        mime.contains("eac3", ignoreCase = true) -> "Dolby Digital Plus (E-AC-3)"
        mime.contains("ac3", ignoreCase = true) -> "Dolby Digital (AC-3)"
        mime.contains("ac4", ignoreCase = true) -> "Dolby AC-4 Atmos"
        mime.contains("mp4a", ignoreCase = true) || mime.contains("aac", ignoreCase = true) -> "AAC-LC"
        mime.contains("opus", ignoreCase = true) -> "Opus"
        mime.contains("flac", ignoreCase = true) -> "FLAC Lossless"
        mime.contains("raw", ignoreCase = true) -> "PCM Raw"
        else -> mime.substringAfter('/').uppercase()
    }

    private fun guessMimeFromPath(path: String): String {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".heic") || lower.endsWith(".heif") -> "image/heic"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".dng") -> "image/x-adobe-dng"
            lower.endsWith(".flac") -> "audio/flac"
            lower.endsWith(".wav") -> "audio/wav"
            else -> "video/mp4"
        }
    }
}
