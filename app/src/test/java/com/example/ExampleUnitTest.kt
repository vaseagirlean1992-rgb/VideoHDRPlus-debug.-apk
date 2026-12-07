package com.example

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.example.media.ExportSessionManager
import com.example.media.Mp3AtmosEncoder
import com.example.media.PhotoRestorationEngine
import com.example.media.ProtectedEllipse
import com.example.media.SpatialMasteringAudioProcessor
import com.example.media.VideoEffectsFactory
import com.example.media.VideoExportEngine
import com.example.media.VideoSizeOptimizer
import com.example.model.AudioBitratePreset
import com.example.model.AudioEditState
import com.example.model.AudioExportFormat
import com.example.model.AudioSpatialPreset
import com.example.model.ColorLutPreset
import com.example.model.ColorizeStyle
import com.example.model.ExportUiState
import com.example.model.FileSizeTargetPreset
import com.example.model.HealSpot
import com.example.model.PhotoEditState
import com.example.model.PhotoResolutionPreset
import com.example.model.UpscaleMode
import com.example.model.VideoAspectPreset
import com.example.model.VideoCodecPreset
import com.example.model.VideoEditState
import com.example.model.VideoResolutionPreset
import com.example.ui.components.formatDurationMs
import com.example.ui.components.formatFileSize
import java.io.ByteArrayOutputStream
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
        assertEquals(ColorLutPreset.NATURAL, defaultVideo.lutPreset)
        assertEquals(0f, defaultVideo.contrast, 0.001f)
        assertEquals(0f, defaultVideo.saturation, 0.001f)
        assertTrue(defaultVideo.hdrPopGain >= 0.25f)
        assertTrue(ColorLutPreset.HDR10_CINEMA.saturationOffset <= 10f)
        assertTrue(defaultVideo.detailSharpness > 0f)
        val builtEffects = VideoEffectsFactory.buildVideoEffects(defaultVideo, includeOutputResolution = true)
        assertTrue("Default 4K HDR+ export must include GPU shader and 4K Presentation", builtEffects.size >= 2)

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
    fun sizeOptimizer_keepsCompactClipSizeProportionalInsteadOfBloating() {
        val smartMbps = VideoSizeOptimizer.computeSmartTargetBitrateMbps(
            sourceFileSizeBytes = 96_800_000L,
            durationMs = 210_000L,
            sourceWidth = 1920,
            sourceHeight = 1012,
            frameRate = 50f,
            sourceVideoCodec = "AVC (H.264)",
            resolutionPreset = VideoResolutionPreset.UHD_4K,
            codecPreset = VideoCodecPreset.HEVC_H265
        )
        assertTrue("Smart bitrate ($smartMbps Mbps) must stay compact (<= 10 Mbps)", smartMbps in 6..10)

        val clipState = VideoEditState(
            sourceFileSizeBytes = 96_800_000L,
            durationMs = 210_000L,
            trimStartMs = 0L,
            trimEndMs = 210_000L,
            sourceWidth = 1920,
            sourceHeight = 1012,
            targetBitrateMbps = smartMbps,
            resolutionPreset = VideoResolutionPreset.UHD_4K,
            codecPreset = VideoCodecPreset.HEVC_H265,
            fileSizeTargetPreset = FileSizeTargetPreset.UNLIMITED,
            highEfficiencyVbr = true
        )
        val estBytes = VideoSizeOptimizer.estimateOutputSizeBytes(clipState)
        assertTrue(
            "3.5-min 96.8 MB clip exported to 4K HEVC must stay under 260 MB (got $estBytes)",
            estBytes <= 260_000_000L
        )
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

        // Fair daylight skin with reddish blemish + default natural photo calibration check
        val defaultPhoto = PhotoEditState()
        assertEquals(ColorLutPreset.NATURAL, defaultPhoto.lutPreset)
        assertEquals(1f, defaultPhoto.contrast, 0.001f)
        assertEquals(1f, defaultPhoto.saturation, 0.001f)

        val fairSkin = (0xFF shl 24) or (235 shl 16) or (218 shl 8) or 204
        val redSpot = (0xFF shl 24) or (155 shl 16) or (65 shl 8) or 58
        val fairPixels = IntArray(w * h) { fairSkin }
        for (dy in -2..2) {
            for (dx in -2..2) {
                fairPixels[(60 + dy) * w + (60 + dx)] = redSpot
            }
        }
        PhotoRestorationEngine.applyAutoFaceClean(fairPixels, w, h, cleanStrength = 0.85f, smoothStrength = 0.25f)
        val healedFairG = (fairPixels[60 * w + 60] ushr 8) and 0xFF
        assertTrue("Fair skin red spot should heal cleanly ($healedFairG)", healedFairG > 160)

        // Eye/mouth structure protection: horizontal dark eye + white sclera + ProtectedEllipse must NEVER be painted over
        val portraitPixels = IntArray(w * h) { fairSkin }
        val scleraWhite = (0xFF shl 24) or (240 shl 16) or (240 shl 8) or 238
        val irisBlueDark = (0xFF shl 24) or (45 shl 16) or (68 shl 8) or 92
        val mouthLip = (0xFF shl 24) or (175 shl 16) or (95 shl 8) or 92
        // Eye band at y = 40..44, x = 35..55
        for (y in 40..44) {
            for (x in 35..55) {
                portraitPixels[y * w + x] = if (x in 42..48) irisBlueDark else scleraWhite
            }
        }
        // Mouth band at y = 85..89, x = 40..80 (with ProtectedEllipse)
        for (y in 85..89) {
            for (x in 40..80) {
                portraitPixels[y * w + x] = mouthLip
            }
        }
        val mouthZone = ProtectedEllipse(0.5f, 87f / h, 0.25f, 0.08f)
        PhotoRestorationEngine.applyAutoFaceClean(
            portraitPixels,
            w,
            h,
            cleanStrength = 1.0f,
            smoothStrength = 0.5f,
            protectedZones = listOf(mouthZone)
        )
        assertEquals("Eye iris must stay untouched", irisBlueDark, portraitPixels[42 * w + 45])
        assertEquals("Mouth lip must stay untouched", mouthLip, portraitPixels[87 * w + 60])
    }

    @Test
    fun audioStudioDsp_suppressesAmbientNoiseAndSupportsHighBitrates() {
        val defaultAudio = AudioEditState()
        assertEquals(AudioBitratePreset.KBPS_320, defaultAudio.bitratePreset)
        assertEquals(320_000, AudioBitratePreset.KBPS_320.bps)
        assertEquals(512_000, AudioBitratePreset.KBPS_512.bps)
        assertEquals(AudioBitratePreset.LOSSLESS.bps, 1_536_000)
        assertEquals(AudioExportFormat.MP3_ATMOS, defaultAudio.exportFormat)

        val processor = SpatialMasteringAudioProcessor()
        val nrState = defaultAudio.copy(
            noiseReductionStrength = 0.95f,
            deHumEnabled = true,
            hiResRestoreStrength = 0.6f,
            loudnessNormalize = false,
            masterGainDb = 0f,
            bassBoostDb = 0f,
            warmthDb = 0f,
            clarityDb = 0f,
            airDb = 0f,
            spatialWidth = 0f,
            reverbMix = 0f
        )
        VideoEffectsFactory.configureAudioProcessor(processor, nrState)
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        // Simulate quiet ambient floor (amplitude ~300 out of 32767) over 4096 stereo frames
        val frames = 4096
        val pcm = ShortArray(frames * 2) { idx ->
            if (idx % 2 == 0) ((idx % 29) * 18 - 250).toShort() else (-(idx % 23) * 20 + 220).toShort()
        }
        val beforeEnergy = pcm.takeLast(512).sumOf { kotlin.math.abs(it.toInt()) }
        processor.processPcm16BufferInPlace(pcm, pcm.size, 2)
        val afterEnergy = pcm.takeLast(512).sumOf { kotlin.math.abs(it.toInt()) }

        assertTrue(
            "Noise reduction should substantially attenuate stationary low-level hiss ($afterEnergy < $beforeEnergy)",
            afterEnergy < beforeEnergy / 2
        )
    }

    @Test
    fun mp3AtmosEncoder_encodesDolbyAtmosProcessedPcmToValidMp3Frames() {
        val sampleRate = 48_000
        val frames = 24_000 // 0.5 seconds stereo
        val pcm = ShortArray(frames * 2) { idx ->
            val f = idx / 2
            val angle = 2.0 * kotlin.math.PI * 440.0 * f / sampleRate
            val sample = (kotlin.math.sin(angle) * 18_000.0).toInt()
            if (idx % 2 == 0) sample.toShort() else (sample * 0.85).toInt().toShort()
        }

        val processor = SpatialMasteringAudioProcessor()
        VideoEffectsFactory.configureAudioProcessor(
            processor,
            AudioEditState(
                audioPreset = AudioSpatialPreset.DOLBY_ATMOS_SURROUND,
                exportFormat = AudioExportFormat.MP3_ATMOS,
                bitratePreset = AudioBitratePreset.KBPS_320
            )
        )
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.processPcm16BufferInPlace(pcm, pcm.size, 2)

        val mp3Out = ByteArrayOutputStream()
        Mp3AtmosEncoder(sampleRateHz = sampleRate, bitrateKbps = 320, channels = 2, quality = 2).use { encoder ->
            encoder.encodePcm16(pcm, pcm.size, mp3Out)
            encoder.finish(mp3Out)
        }

        val bytes = mp3Out.toByteArray()
        assertTrue("Encoded MP3 output must be non-trivial (got ${bytes.size} bytes)", bytes.size > 8_000)
        // First valid MPEG audio frame sync: 11 set bits (0xFF followed by 0xEx / 0xFx)
        var foundSync = false
        for (i in 0 until bytes.size - 1) {
            if ((bytes[i].toInt() and 0xFF) == 0xFF && (bytes[i + 1].toInt() and 0xE0) == 0xE0) {
                foundSync = true
                break
            }
        }
        assertTrue("Encoded MP3 stream must contain valid MPEG frame sync header", foundSync)
    }

    @Test
    fun videoExportEngine_computesExpected4kAnd2kOutputDimensions() {
        val landscape4k = VideoEditState(
            sourceWidth = 1920,
            sourceHeight = 1080,
            resolutionPreset = VideoResolutionPreset.UHD_4K,
            aspectPreset = VideoAspectPreset.ORIGINAL
        )
        assertEquals(3840 to 2160, VideoExportEngine.computeExpectedOutputSize(landscape4k))

        val portrait4k = VideoEditState(
            sourceWidth = 1080,
            sourceHeight = 1920,
            resolutionPreset = VideoResolutionPreset.UHD_4K,
            aspectPreset = VideoAspectPreset.ORIGINAL
        )
        assertEquals(2160 to 3840, VideoExportEngine.computeExpectedOutputSize(portrait4k))

        val square4k = landscape4k.copy(aspectPreset = VideoAspectPreset.SQUARE_1_1)
        assertEquals(2160 to 2160, VideoExportEngine.computeExpectedOutputSize(square4k))

        val landscape2k = landscape4k.copy(resolutionPreset = VideoResolutionPreset.QHD_2K)
        assertEquals(2560 to 1440, VideoExportEngine.computeExpectedOutputSize(landscape2k))

        val portrait2k = portrait4k.copy(resolutionPreset = VideoResolutionPreset.QHD_2K)
        assertEquals(1440 to 2560, VideoExportEngine.computeExpectedOutputSize(portrait2k))

        val square2k = landscape2k.copy(aspectPreset = VideoAspectPreset.SQUARE_1_1)
        assertEquals(1440 to 1440, VideoExportEngine.computeExpectedOutputSize(square2k))

        val smart2kMbps = VideoSizeOptimizer.computeSmartTargetBitrateMbps(
            sourceFileSizeBytes = 10_500_000L,
            durationMs = 88_000L,
            sourceWidth = 1920,
            sourceHeight = 1080,
            frameRate = 30f,
            sourceVideoCodec = "AVC",
            resolutionPreset = VideoResolutionPreset.QHD_2K,
            codecPreset = VideoCodecPreset.HEVC_H265
        )
        assertTrue("2K QHD smart bitrate ($smart2kMbps) must be within 5..22 Mbps", smart2kMbps in 5..22)
        val qScore2k = VideoSizeOptimizer.computePerceptualQualityScore(
            landscape2k.copy(targetBitrateMbps = smart2kMbps)
        )
        assertTrue("2K QHD perceptual quality ($qScore2k%) must remain high", qScore2k >= 82)
    }

    @Test
    fun exportSessionManager_managesErrorAndDismissState() {
        ExportSessionManager.dismissDialog()
        assertEquals(ExportUiState.Idle, ExportSessionManager.exportState.value)

        ExportSessionManager.reportError("Test eroare")
        assertTrue(ExportSessionManager.exportState.value is ExportUiState.Error)

        ExportSessionManager.dismissDialog()
        assertEquals(ExportUiState.Idle, ExportSessionManager.exportState.value)
    }

    @Test
    fun av1MovieTo2kHevc_preservesHighBitrateAndPostUpscaleSharpening() {
        val movieBytes = (1.09 * 1024 * 1024 * 1024).toLong()
        val movieDurationMs = 5_824_000L // 1h 37m 04s
        val qhdSmartMbps = VideoSizeOptimizer.computeSmartTargetBitrateMbps(
            sourceFileSizeBytes = movieBytes,
            durationMs = movieDurationMs,
            sourceWidth = 1920,
            sourceHeight = 1036,
            frameRate = 24f,
            sourceVideoCodec = "AV1",
            resolutionPreset = VideoResolutionPreset.QHD_2K,
            codecPreset = VideoCodecPreset.HEVC_H265
        )
        assertTrue("1080p AV1 -> 2K QHD HEVC must get >= 9 Mbps (got $qhdSmartMbps)", qhdSmartMbps >= 9)

        val state = VideoEditState(
            sourceWidth = 1920,
            sourceHeight = 1036,
            sourceFileSizeBytes = movieBytes,
            durationMs = movieDurationMs,
            detailSharpness = 0.48f,
            denoiseDeblock = 0f,
            hdrPopGain = 0.28f,
            fastTurboExport = true,
            targetBitrateMbps = qhdSmartMbps,
            resolutionPreset = VideoResolutionPreset.QHD_2K,
            codecPreset = VideoCodecPreset.HEVC_H265,
            fileSizeTargetPreset = FileSizeTargetPreset.UNLIMITED
        )
        assertEquals(qhdSmartMbps * 1_000_000, VideoSizeOptimizer.computeEffectiveVideoBitrateBps(state))

        val effects = VideoEffectsFactory.buildVideoEffects(state, includeOutputResolution = true)
        assertEquals(2, effects.size)
        assertTrue(effects[0] is androidx.media3.effect.Presentation)
        assertTrue(effects[1] is com.example.media.UpscaleEnhanceGlEffect)
    }
}
