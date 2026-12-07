package com.example.media

import com.example.model.FileSizeTargetPreset
import com.example.model.VideoCodecPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
import kotlin.math.roundToInt

/**
 * Computes optimal HEVC/AV1/H.264 video bitrates so large 4 GB+ videos or movies
 * are compressed cleanly to <= 2 GB (or any custom target) while maximizing
 * perceptual 4K/HDR quality via VBR and codec efficiency tuning.
 */
object VideoSizeOptimizer {

    const val FOUR_GB_THRESHOLD_BYTES: Long = 3_800_000_000L
    const val SAFE_TWO_GB_BYTES: Long = 1_920_000_000L
    private const val CONTAINER_OVERHEAD_FACTOR = 1.015
    private const val AUDIO_BITRATE_BPS = 256_000L
    private const val MIN_VIDEO_BITRATE_BPS = 1_200_000L

    fun isLarge4GbPlus(fileSizeBytes: Long): Boolean = fileSizeBytes >= FOUR_GB_THRESHOLD_BYTES

    fun effectiveDurationSeconds(state: VideoEditState): Double {
        val rawMs = when {
            state.trimEndMs > state.trimStartMs -> state.trimEndMs - state.trimStartMs
            state.durationMs > 0L -> state.durationMs
            else -> 5_000L
        }
        val speed = state.playbackSpeed.coerceAtLeast(0.25f)
        return (rawMs.toDouble() / 1000.0 / speed).coerceAtLeast(0.5)
    }

    fun targetMaxBytes(state: VideoEditState): Long? = when (state.fileSizeTargetPreset) {
        FileSizeTargetPreset.UNLIMITED -> null
        FileSizeTargetPreset.UNDER_2GB -> SAFE_TWO_GB_BYTES
        FileSizeTargetPreset.UNDER_1GB -> 960_000_000L
        FileSizeTargetPreset.CUSTOM -> state.customMaxSizeMb.coerceIn(100, 8_000) * 1_000_000L
    }

    fun computeSmartTargetBitrateMbps(
        sourceFileSizeBytes: Long,
        durationMs: Long,
        sourceWidth: Int,
        sourceHeight: Int,
        frameRate: Float,
        sourceVideoCodec: String,
        resolutionPreset: VideoResolutionPreset,
        codecPreset: VideoCodecPreset
    ): Int {
        val isDenseModernSource = sourceVideoCodec.contains("AV1", ignoreCase = true) ||
            sourceVideoCodec.contains("VP9", ignoreCase = true) ||
            sourceVideoCodec.contains("HEVC", ignoreCase = true) ||
            sourceVideoCodec.contains("265", ignoreCase = true)
        val isAv1Source = sourceVideoCodec.contains("AV1", ignoreCase = true)

        val codecFactor = when (codecPreset) {
            VideoCodecPreset.AV1 -> if (isAv1Source) 1.05 else 0.56
            VideoCodecPreset.HEVC_H265 -> when {
                isAv1Source -> 1.65
                isDenseModernSource -> 1.05
                else -> 0.68
            }
            VideoCodecPreset.AVC_H264 -> when {
                isAv1Source -> 2.35
                isDenseModernSource -> 1.55
                else -> 1.08
            }
        }

        if (sourceFileSizeBytes <= 0L || durationMs <= 0L) {
            val fallback = when (resolutionPreset) {
                VideoResolutionPreset.UHD_4K -> 16.0
                VideoResolutionPreset.QHD_2K -> 12.0
                VideoResolutionPreset.ORIGINAL -> 12.0
                VideoResolutionPreset.FHD_1080 -> 8.0
                VideoResolutionPreset.HD_720 -> 4.0
            }
            return (fallback * if (codecPreset == VideoCodecPreset.AVC_H264) 1.35 else 1.0)
                .roundToInt()
                .coerceIn(3, 30)
        }

        val durationSec = (durationMs.toDouble() / 1000.0).coerceAtLeast(1.0)
        val sourceTotalMbps = (sourceFileSizeBytes.toDouble() * 8.0) / durationSec / 1_000_000.0
        val sourceVideoMbps = (sourceTotalMbps - 0.192).coerceAtLeast(0.8)

        val srcPixels = (sourceWidth.toDouble() * sourceHeight.toDouble())
            .takeIf { it > 0.0 } ?: (1920.0 * 1080.0)
        val dstPixels = when (resolutionPreset) {
            VideoResolutionPreset.UHD_4K -> 3840.0 * 2160.0
            VideoResolutionPreset.QHD_2K -> 2560.0 * 1440.0
            VideoResolutionPreset.FHD_1080 -> 1920.0 * 1080.0
            VideoResolutionPreset.HD_720 -> 1280.0 * 720.0
            VideoResolutionPreset.ORIGINAL -> srcPixels
        }
        val pixelRatio = (dstPixels / srcPixels).coerceIn(0.4, 4.0)
        val detailMultiplier = kotlin.math.sqrt(pixelRatio)
        val fpsFactor = if (frameRate >= 45f) 1.15 else 1.0

        val idealMbps = sourceVideoMbps * detailMultiplier * codecFactor * fpsFactor * 1.15
        val minAllowed = when (resolutionPreset) {
            VideoResolutionPreset.UHD_4K -> if (isAv1Source) 12 else 6
            VideoResolutionPreset.QHD_2K -> if (isAv1Source) 9 else 6
            VideoResolutionPreset.ORIGINAL -> if (isAv1Source) 6 else 4
            VideoResolutionPreset.FHD_1080 -> if (isAv1Source) 6 else 3
            VideoResolutionPreset.HD_720 -> 2
        }
        val maxAllowed = when (resolutionPreset) {
            VideoResolutionPreset.UHD_4K -> 28
            VideoResolutionPreset.QHD_2K -> 22
            VideoResolutionPreset.ORIGINAL -> 24
            VideoResolutionPreset.FHD_1080 -> 14
            VideoResolutionPreset.HD_720 -> 8
        }
        return idealMbps.roundToInt().coerceIn(minAllowed, maxAllowed)
    }

    fun nominalBitrateBps(state: VideoEditState): Int {
        val userMbps = state.targetBitrateMbps.coerceIn(3, 80)
        val effectiveMbps = when (state.resolutionPreset) {
            VideoResolutionPreset.UHD_4K -> userMbps.toDouble()
            VideoResolutionPreset.QHD_2K -> userMbps.toDouble()
            VideoResolutionPreset.ORIGINAL -> userMbps.toDouble()
            VideoResolutionPreset.FHD_1080 -> (userMbps * 0.80).coerceAtLeast(3.0)
            VideoResolutionPreset.HD_720 -> (userMbps * 0.50).coerceAtLeast(2.0)
        }
        return (effectiveMbps * 1_000_000.0).roundToInt()
    }

    fun computeEffectiveVideoBitrateBps(state: VideoEditState): Int {
        val nominal = nominalBitrateBps(state).toLong()
        val maxBytes = targetMaxBytes(state) ?: return nominal.toInt()

        val durationSec = effectiveDurationSeconds(state)
        val audioBps = if (state.muteOriginalAudio && state.audioOverlayUri == null) 0L else AUDIO_BITRATE_BPS
        val usableBits = (maxBytes.toDouble() / CONTAINER_OVERHEAD_FACTOR) * 8.0
        val maxTotalBps = (usableBits / durationSec).toLong()
        val maxVideoBps = (maxTotalBps - audioBps).coerceAtLeast(MIN_VIDEO_BITRATE_BPS)

        return minOf(nominal, maxVideoBps).toInt()
    }

    fun estimateOutputSizeBytes(state: VideoEditState): Long {
        val durationSec = effectiveDurationSeconds(state)
        val videoBps = computeEffectiveVideoBitrateBps(state).toLong()
        val audioBps = if (state.muteOriginalAudio && state.audioOverlayUri == null) 0L else AUDIO_BITRATE_BPS
        val totalBytes = ((videoBps + audioBps).toDouble() * durationSec / 8.0) * CONTAINER_OVERHEAD_FACTOR
        return totalBytes.toLong().coerceAtLeast(1024L)
    }

    fun computeSavingsPercent(state: VideoEditState): Int {
        val source = state.sourceFileSizeBytes
        if (source <= 0L) return 0
        val estimated = estimateOutputSizeBytes(state)
        if (estimated >= source) return 0
        return (((source - estimated).toDouble() / source.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(0, 95)
    }

    /**
     * Estimates perceptual visual quality retention (82%..99%) factoring in
     * HEVC/AV1 compression advantage over H.264 and VBR allocation.
     */
    fun computePerceptualQualityScore(state: VideoEditState): Int {
        val videoMbps = computeEffectiveVideoBitrateBps(state) / 1_000_000.0
        val codecGain = when (state.codecPreset) {
            VideoCodecPreset.AV1 -> 2.05
            VideoCodecPreset.HEVC_H265 -> 1.85
            VideoCodecPreset.AVC_H264 -> 1.0
        }
        val vbrBoost = if (state.highEfficiencyVbr) 1.12 else 1.0
        val targetReferenceMbps = when (state.resolutionPreset) {
            VideoResolutionPreset.UHD_4K -> 26.0
            VideoResolutionPreset.QHD_2K -> 18.0
            VideoResolutionPreset.FHD_1080 -> 12.0
            VideoResolutionPreset.HD_720 -> 6.0
            VideoResolutionPreset.ORIGINAL -> 20.0
        }
        val effectiveEquivalent = videoMbps * codecGain * vbrBoost
        val ratio = (effectiveEquivalent / targetReferenceMbps).coerceIn(0.25, 1.5)
        return (78.0 + (ratio * 15.0)).roundToInt().coerceIn(82, 99)
    }
}
