package com.example

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.example.media.PhotoRestorationEngine
import com.example.media.SpatialMasteringAudioProcessor
import com.example.media.VideoEffectsFactory
import com.example.media.VideoSizeOptimizer
import com.example.model.AudioSpatialPreset
import com.example.model.ColorLutPreset
import com.example.model.ColorizeStyle
import com.example.model.FileSizeTargetPreset
import com.example.model.HealSpot
import com.example.model.PhotoEditState
import com.example.model.PhotoResolutionPreset
import com.example.model.UpscaleMode
import com.example.model.VideoCodecPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
import com.example.ui.components.formatDurationMs
import com.example.ui.components.formatFileSize
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun spatialAudioProcessor_processesStereoPcm16WithoutClipping() {
        val processor = SpatialMasteringAudioProcessor()
        val state = VideoEditState(
            audioPreset = AudioSpatialPreset.DOLBY_ATMOS_SURROUND,
            spatialWidth = 0.85f,
            bassBoostDb = 4.5f,
            clarityDb = 3.5f,
            masterGainDb = 2.0f,
            muteOriginalAudio = false
        )
        VideoEffectsFactory.configureAudioProcessor(processor, state)
        assertTrue(processor.enabled)

        val configured = processor.configure(
            AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)
        )
        assertEquals(2, configured.channelCount)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val input = ByteBuffer.allocateDirect(64 * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until 64) {
            input.putShort(((i % 16) * 1000).toShort())
            input.putShort((-(i % 16) * 800).toShort())
        }
        input.flip()

        processor.queueInput(input)
        val out = processor.getOutput()
        assertEquals(64 * 4, out.remaining())

        VideoEffectsFactory.configureAudioProcessor(processor, state.copy(muteOriginalAudio = true))
        assertFalse(processor.enabled)
    }

    @Test
    fun modelsAndFormatters_renderExpectedValues() {
        val photo = PhotoEditState(lutPreset = ColorLutPreset.GOLDEN_HOUR, hdrGainBoost = 0.7f)
        assertEquals(0.7f, photo.hdrGainBoost, 0.001f)
        assertEquals("01:05", formatDurationMs(65_000L))
        assertEquals("2.5 MB", formatFileSize((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun uhd4kUpscalePresets_defaultToAutoAnd3840x2160p() {
        val defaultVideo = VideoEditState()
        assertEquals(UpscaleMode.AUTO, defaultVideo.upscaleMode)
        assertEquals(VideoResolutionPreset.UHD_4K, defaultVideo.resolutionPreset)
        assertEquals(3840, VideoResolutionPreset.UHD_4K.targetWidth)
        assertEquals(2160, VideoResolutionPreset.UHD_4K.targetHeight)
        assertTrue(defaultVideo.detailSharpness > 0f)

        val defaultPhoto = PhotoEditState()
        assertEquals(UpscaleMode.AUTO, defaultPhoto.upscaleMode)
        assertEquals(PhotoResolutionPreset.UHD_4K_3840, defaultPhoto.resolutionPreset)
        assertEquals(3840, PhotoResolutionPreset.UHD_4K_3840.maxEdgePx)
    }

    @Test
    fun sizeOptimizer_compresses4GbVideoUnder2GbWithHighQuality() {
        assertTrue(VideoSizeOptimizer.isLarge4GbPlus(4_200_000_000L))
        assertFalse(VideoSizeOptimizer.isLarge4GbPlus(1_500_000_000L))

        // 15-minute 4.5 GB movie compressed to <= 2 GB in 4K HEVC VBR
        val largeMovieState = VideoEditState(
            sourceFileSizeBytes = 4_500_000_000L,
            durationMs = 15 * 60 * 1000L,
            trimStartMs = 0L,
            trimEndMs = 15 * 60 * 1000L,
            resolutionPreset = VideoResolutionPreset.UHD_4K,
            codecPreset = VideoCodecPreset.HEVC_H265,
            fileSizeTargetPreset = FileSizeTargetPreset.UNDER_2GB,
            highEfficiencyVbr = true
        )

        val estimatedBytes = VideoSizeOptimizer.estimateOutputSizeBytes(largeMovieState)
        assertTrue("Estimated output ($estimatedBytes) must be <= 2 GB", estimatedBytes <= 2_000_000_000L)
        assertTrue(VideoSizeOptimizer.computeSavingsPercent(largeMovieState) >= 50)
        assertTrue(VideoSizeOptimizer.computePerceptualQualityScore(largeMovieState) >= 90)
    }

    @Test
    fun photoRestorationEngine_cleansSkinSpotsAndColorizesBwPhoto() {
        val w = 120
        val h = 120
        val skinColor = (0xFF shl 24) or (218 shl 16) or (165 shl 8) or 132
        val darkSpot = (0xFF shl 24) or (75 shl 16) or (40 shl 8) or 30
        val skinPixels = IntArray(w * h) { skinColor }

        // Place dark spot at center (60, 60) and manual spot at (30, 30)
        for (dy in -1..1) {
            for (dx in -1..1) {
                skinPixels[(60 + dy) * w + (60 + dx)] = darkSpot
                skinPixels[(30 + dy) * w + (30 + dx)] = darkSpot
            }
        }

        PhotoRestorationEngine.applyAutoFaceClean(skinPixels, w, h, cleanStrength = 0.9f, smoothStrength = 0.2f)
        val healedAutoR = (skinPixels[60 * w + 60] ushr 16) and 0xFF
        assertTrue("Auto face clean should brighten dark spot toward skin tone ($healedAutoR)", healedAutoR > 160)

        PhotoRestorationEngine.applyManualSpotHeals(skinPixels, w, h, listOf(HealSpot(0.25f, 0.25f, 0.04f)))
        val healedManualR = (skinPixels[30 * w + 30] ushr 16) and 0xFF
        assertTrue("Manual spot heal should restore skin tone ($healedManualR)", healedManualR > 180)

        // Monochrome faded vintage buffer with white dust speck
        val bwPixels = IntArray(w * h) { idx ->
            val y = idx / w
            val gray = 85 + (y * 70) / h
            (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }
        bwPixels[40 * w + 40] = 0xFFFFFFFF.toInt()
        assertTrue(PhotoRestorationEngine.isMonochromeOrFaded(bwPixels, w, h))

        PhotoRestorationEngine.applyOldPhotoRestore(bwPixels, w, h, strength = 0.85f)
        val despeckledLuma = (bwPixels[40 * w + 40] ushr 16) and 0xFF
        assertTrue("Dust speck should be suppressed ($despeckledLuma)", despeckledLuma < 170)

        PhotoRestorationEngine.applyColorizeBw(bwPixels, w, h, strength = 0.9f, style = ColorizeStyle.NATURAL_PORTRAIT)
        val centerC = bwPixels[60 * w + 60]
        val cr = (centerC ushr 16) and 0xFF
        val cg = (centerC ushr 8) and 0xFF
        val cb = centerC and 0xFF
        assertTrue("Colorized center pixel should gain natural warm chroma ($cr,$cg,$cb)", cr > cb + 8)
    }
}
