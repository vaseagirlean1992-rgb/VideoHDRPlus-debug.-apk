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

    fun nominalBitrateBps(state: VideoEditState): Int = when (state.resolutionPreset) {
        VideoResolutionPreset.UHD_4K -> state.targetBitrateMbps.coerceIn(12, 90) * 1_000_000
        VideoResolutionPreset.FHD_1080 -> 20_000_000
        VideoResolutionPreset.HD_720 -> 10_000_000
        VideoResolutionPreset.ORIGINAL -> 30_000_000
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
            VideoResolutionPreset.UHD_4K -> 32.0
            VideoResolutionPreset.FHD_1080 -> 14.0
            VideoResolutionPreset.HD_720 -> 7.0
            VideoResolutionPreset.ORIGINAL -> 22.0
        }
        val effectiveEquivalent = videoMbps * codecGain * vbrBoost
        val ratio = (effectiveEquivalent / targetReferenceMbps).coerceIn(0.25, 1.5)
        return (78.0 + (ratio * 15.0)).roundToInt().coerceIn(82, 99)
    }
}
