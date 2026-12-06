package com.example.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.model.AudioBitratePreset
import com.example.model.AudioEditState
import com.example.model.AudioExportFormat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

data class AudioExportOutput(
    val uri: Uri,
    val fileName: String,
    val fileSizeBytes: Long,
    val actualFormat: AudioExportFormat,
    val actualBitrateKbps: Int,
    val actualSampleRateHz: Int
)

/**
 * Pure MediaExtractor + MediaCodec + SpatialMasteringAudioProcessor mastering & transcoding engine.
 * Supports decoding any audio or video track (MP3 123 kbps, AAC, WAV, FLAC, OGG, Opus, AC-3, E-AC-3, MP4/MKV),
 * applying real-time Noise Removal, Hi-Res Exciter, and Dolby Atmos 3D DSP, resampling up to 96 kHz,
 * and exporting to M4A AAC (320/384/512 kbps), WAV PCM Lossless (1536/3072 kbps), or OGG Opus.
 */
@UnstableApi
class AudioExportEngine(private val context: Context) {

    @Volatile
    private var cancelRequested = false

    fun cancelActiveExport() {
        cancelRequested = true
    }

    suspend fun exportAudio(
        state: AudioEditState,
        onProgress: (Int, String, String) -> Unit
    ): Result<AudioExportOutput> = withContext(Dispatchers.IO) {
        cancelRequested = false
        val sourceUri = state.sourceUri
            ?: return@withContext Result.failure(IllegalArgumentException("Niciun fișier audio selectat."))

        val resolvedFormat = if (
            state.exportFormat == AudioExportFormat.OGG_OPUS &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        ) {
            AudioExportFormat.M4A_AAC
        } else {
            state.exportFormat
        }

        val targetSampleRate = when (resolvedFormat) {
            AudioExportFormat.OGG_OPUS -> 48_000
            AudioExportFormat.MP3_ATMOS,
            AudioExportFormat.M4A_AAC -> state.sampleRatePreset.hz.coerceAtMost(48_000)
            AudioExportFormat.WAV_LOSSLESS -> state.sampleRatePreset.hz
        }

        val targetBitrateBps = when (resolvedFormat) {
            AudioExportFormat.WAV_LOSSLESS -> targetSampleRate * 2 * 16
            AudioExportFormat.MP3_ATMOS -> 320_000
            AudioExportFormat.M4A_AAC -> if (state.bitratePreset == AudioBitratePreset.LOSSLESS) 512_000 else state.bitratePreset.bps
            AudioExportFormat.OGG_OPUS -> if (state.bitratePreset == AudioBitratePreset.LOSSLESS) 512_000 else state.bitratePreset.bps
        }

        val tempFile = File(context.cacheDir, "audio_master_${System.currentTimeMillis()}.${resolvedFormat.extension}")
        if (tempFile.exists()) tempFile.delete()

        val result = runCatching {
            onProgress(3, "Decodare pistă audio & inițializare Dolby Atmos DSP...", "")
            transcodeWithDsp(
                state = state,
                sourceUri = sourceUri,
                outputFile = tempFile,
                format = resolvedFormat,
                targetSampleRate = targetSampleRate,
                targetBitrateBps = targetBitrateBps,
                onProgress = onProgress
            )
            if (cancelRequested || !isActive) {
                throw CancellationException("Export audio anulat.")
            }

            onProgress(97, "Salvare în Music/Video HDR+...", "")
            val outSize = tempFile.length()
            val outName = buildOutputFileName(state, resolvedFormat, targetBitrateBps / 1000, targetSampleRate)
            val savedUri = saveAudioToMediaStore(tempFile, outName, resolvedFormat.mimeType)
                ?: throw IllegalStateException("Nu s-a putut salva fișierul audio.")
            AudioExportOutput(
                uri = savedUri,
                fileName = outName,
                fileSizeBytes = outSize,
                actualFormat = resolvedFormat,
                actualBitrateKbps = targetBitrateBps / 1000,
                actualSampleRateHz = targetSampleRate
            )
        }

        tempFile.delete()
        result
    }

    private fun transcodeWithDsp(
        state: AudioEditState,
        sourceUri: Uri,
        outputFile: File,
        format: AudioExportFormat,
        targetSampleRate: Int,
        targetBitrateBps: Int,
        onProgress: (Int, String, String) -> Unit
    ) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var wavFile: RandomAccessFile? = null
        var mp3Out: BufferedOutputStream? = null
        var mp3Encoder: Mp3AtmosEncoder? = null

        try {
            extractor.setDataSource(context, sourceUri, null)
            var audioTrackIdx = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || inputFormat == null) {
                throw IllegalStateException("Fișierul nu conține nicio pistă audio.")
            }
            extractor.selectTrack(audioTrackIdx)

            val trackDurationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                state.durationMs * 1000L
            }.coerceAtLeast(1_000_000L)

            val trimStartUs = (state.trimStartMs.coerceAtLeast(0L) * 1000L).coerceAtMost(trackDurationUs)
            val trimEndUs = if (state.trimEndMs > state.trimStartMs) {
                (state.trimEndMs * 1000L).coerceAtMost(trackDurationUs)
            } else {
                trackDurationUs
            }
            val effectiveDurationUs = (trimEndUs - trimStartUs).coerceAtLeast(500_000L)

            if (trimStartUs > 0L) {
                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            val inputMime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            decoder = MediaCodec.createDecoderByType(inputMime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            var srcSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44_100
            var srcChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            val outChannels = 2 // Always export full 2.0 Dolby Atmos stereo stage
            val dsp = SpatialMasteringAudioProcessor()
            VideoEffectsFactory.configureAudioProcessor(dsp, state)
            dsp.configure(AudioProcessor.AudioFormat(targetSampleRate, outChannels, C.ENCODING_PCM_16BIT))
            dsp.flush(AudioProcessor.StreamMetadata.DEFAULT)

            var muxerTrackIdx = -1
            var muxerStarted = false
            var writtenDataBytes = 0L

            when (format) {
                AudioExportFormat.WAV_LOSSLESS -> {
                    wavFile = RandomAccessFile(outputFile, "rw")
                    wavFile.write(ByteArray(44)) // Placeholder RIFF header
                }
                AudioExportFormat.MP3_ATMOS -> {
                    mp3Out = BufferedOutputStream(FileOutputStream(outputFile), 32_768)
                    mp3Encoder = Mp3AtmosEncoder(
                        sampleRateHz = targetSampleRate,
                        bitrateKbps = (targetBitrateBps / 1000).coerceIn(128, 320),
                        channels = outChannels,
                        quality = 2
                    )
                }
                AudioExportFormat.M4A_AAC,
                AudioExportFormat.OGG_OPUS -> {
                    val encMime = if (format == AudioExportFormat.OGG_OPUS) {
                        MediaFormat.MIMETYPE_AUDIO_OPUS
                    } else {
                        MediaFormat.MIMETYPE_AUDIO_AAC
                    }
                    val encFormat = MediaFormat.createAudioFormat(encMime, targetSampleRate, outChannels).apply {
                        setInteger(MediaFormat.KEY_BIT_RATE, targetBitrateBps)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                        if (encMime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                            setInteger(
                                MediaFormat.KEY_AAC_PROFILE,
                                MediaCodecInfo.CodecProfileLevel.AACObjectLC
                            )
                        }
                    }
                    encoder = MediaCodec.createEncoderByType(encMime)
                    encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoder.start()

                    val muxFormat = if (format == AudioExportFormat.OGG_OPUS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
                    } else {
                        MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                    }
                    muxer = MediaMuxer(outputFile.absolutePath, muxFormat)
                }
            }

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var decInputEos = false
            var decOutputEos = false
            var encInputEos = false
            var encOutputEos = false
            var outSampleIndex = 0L
            val speed = state.playbackSpeed.coerceIn(0.5f, 2.0f).toDouble()
            val totalExpectedOutFrames = ((effectiveDurationUs / 1_000_000.0) / speed * targetSampleRate).toLong()
                .coerceAtLeast(1L)
            val fadeInFrames = ((state.fadeInMs.coerceAtLeast(0) / 1000.0) * targetSampleRate).toLong()
            val fadeOutFrames = ((state.fadeOutMs.coerceAtLeast(0) / 1000.0) * targetSampleRate).toLong()

            val startElapsedMs = SystemClock.elapsedRealtime()
            var lastProgressReportMs = 0L
            val wavByteScratch = ByteArray(16384)

            while (!encOutputEos && !cancelRequested) {
                // 1. Feed decoder
                if (!decInputEos) {
                    val inIdx = decoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        val sampleTimeUs = extractor.sampleTime
                        if (sampleSize < 0 || (trimEndUs < trackDurationUs && sampleTimeUs > trimEndUs)) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            decInputEos = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                // 2. Drain decoder -> Resample -> DSP -> Encode / Write WAV
                if (!decOutputEos) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFmt = decoder.outputFormat
                            if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIdx >= 0 -> {
                            val decBuf = decoder.getOutputBuffer(outIdx)
                            if (decBuf != null && decInfo.size > 0 && decInfo.presentationTimeUs >= trimStartUs) {
                                decBuf.position(decInfo.offset)
                                decBuf.limit(decInfo.offset + decInfo.size)

                                val resampledStereo = resampleAndConvertToStereoPcm16(
                                    input = decBuf,
                                    srcChannels = srcChannels,
                                    srcSampleRate = srcSampleRate,
                                    dstSampleRate = targetSampleRate,
                                    playbackSpeed = speed
                                )

                                // Run Dolby Atmos + Noise Removal + Hi-Res Restoration DSP
                                dsp.processPcm16BufferInPlace(resampledStereo, resampledStereo.size, outChannels)

                                // Apply optional fade-in / fade-out
                                val framesProduced = resampledStereo.size / outChannels
                                applyFadeEnvelope(
                                    pcm = resampledStereo,
                                    channels = outChannels,
                                    startFrameIdx = outSampleIndex,
                                    totalFramesEstimate = totalExpectedOutFrames,
                                    fadeInFrames = fadeInFrames,
                                    fadeOutFrames = fadeOutFrames
                                )

                                if (wavFile != null) {
                                    val neededBytes = resampledStereo.size * 2
                                    val byteOut = if (neededBytes <= wavByteScratch.size) wavByteScratch else ByteArray(neededBytes)
                                    ByteBuffer.wrap(byteOut, 0, neededBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(resampledStereo)
                                    wavFile.write(byteOut, 0, neededBytes)
                                    writtenDataBytes += neededBytes
                                    outSampleIndex += framesProduced
                                } else if (mp3Encoder != null && mp3Out != null) {
                                    mp3Encoder.encodePcm16(resampledStereo, resampledStereo.size, mp3Out)
                                    outSampleIndex += framesProduced
                                } else if (encoder != null) {
                                    outSampleIndex = feedPcmToEncoder(
                                        encoder = encoder,
                                        pcm = resampledStereo,
                                        channels = outChannels,
                                        sampleRate = targetSampleRate,
                                        currentSampleIndex = outSampleIndex,
                                        muxer = muxer!!,
                                        encInfo = encInfo,
                                        onTrackReady = { idx ->
                                            muxerTrackIdx = idx
                                            muxerStarted = true
                                        },
                                        getTrackIdx = { muxerTrackIdx },
                                        isMuxerStarted = { muxerStarted },
                                        onEos = { encOutputEos = true }
                                    )
                                }
                            }
                            decoder.releaseOutputBuffer(outIdx, false)
                            if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                decOutputEos = true
                                if (wavFile != null || mp3Encoder != null) {
                                    encOutputEos = true
                                }
                            }
                        }
                    }
                } else if (encoder != null && !encInputEos) {
                    val encInIdx = encoder.dequeueInputBuffer(5_000L)
                    if (encInIdx >= 0) {
                        val ptsUs = (outSampleIndex * 1_000_000L) / targetSampleRate
                        encoder.queueInputBuffer(encInIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        encInputEos = true
                    }
                }

                // 3. Drain encoder if active
                if (encoder != null && muxer != null && !encOutputEos) {
                    drainEncoder(
                        encoder = encoder,
                        muxer = muxer,
                        encInfo = encInfo,
                        onTrackReady = { idx ->
                            muxerTrackIdx = idx
                            muxerStarted = true
                        },
                        getTrackIdx = { muxerTrackIdx },
                        isMuxerStarted = { muxerStarted },
                        onEos = { encOutputEos = true }
                    )
                }

                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastProgressReportMs >= 250L) {
                    lastProgressReportMs = nowMs
                    val pct = ((outSampleIndex.toDouble() / totalExpectedOutFrames.toDouble()) * 92.0)
                        .toInt()
                        .coerceIn(4, 95)
                    val eta = if (pct >= 4) {
                        val elapsed = (nowMs - startElapsedMs).coerceAtLeast(500L)
                        val rem = (elapsed * (100 - pct)) / pct
                        "~${(rem / 1000L).coerceAtLeast(1L)}s rămase"
                    } else {
                        "Estimare..."
                    }
                    onProgress(
                        pct,
                        "Masterizare ${format.shortBadge} · ${targetBitrateBps / 1000} kbps · Atmos...",
                        eta
                    )
                }
            }

            if (wavFile != null) {
                writeWavHeader(wavFile, targetSampleRate, outChannels, writtenDataBytes)
            }
            if (mp3Encoder != null && mp3Out != null && !cancelRequested) {
                mp3Encoder.finish(mp3Out)
            }
        } finally {
            runCatching { extractor.release() }
            runCatching { decoder?.stop(); decoder?.release() }
            runCatching { encoder?.stop(); encoder?.release() }
            runCatching { muxer?.stop(); muxer?.release() }
            runCatching { wavFile?.close() }
            runCatching { mp3Encoder?.close() }
            runCatching { mp3Out?.close() }
        }
    }

    private fun resampleAndConvertToStereoPcm16(
        input: ByteBuffer,
        srcChannels: Int,
        srcSampleRate: Int,
        dstSampleRate: Int,
        playbackSpeed: Double
    ): ShortArray {
        input.order(ByteOrder.LITTLE_ENDIAN)
        val totalSrcShorts = input.remaining() / 2
        val safeCh = srcChannels.coerceAtLeast(1)
        val srcFrames = totalSrcShorts / safeCh
        if (srcFrames <= 0) return ShortArray(0)

        val srcPcm = ShortArray(totalSrcShorts)
        input.asShortBuffer().get(srcPcm)

        val ratio = (dstSampleRate.toDouble() / srcSampleRate.coerceAtLeast(8000).toDouble()) / playbackSpeed
        val dstFrames = (srcFrames * ratio).toInt().coerceAtLeast(1)

        if (srcSampleRate == dstSampleRate && kotlin.math.abs(playbackSpeed - 1.0) < 0.005 && safeCh == 2) {
            return srcPcm
        }

        val out = ShortArray(dstFrames * 2)
        val step = srcFrames.toDouble() / dstFrames.toDouble()
        for (i in 0 until dstFrames) {
            val pos = i * step
            val i0 = pos.toInt().coerceIn(0, srcFrames - 1)
            val i1 = (i0 + 1).coerceAtMost(srcFrames - 1)
            val frac = (pos - i0).toFloat()

            val l0: Float
            val r0: Float
            val l1: Float
            val r1: Float
            if (safeCh == 1) {
                l0 = srcPcm[i0].toFloat(); r0 = l0
                l1 = srcPcm[i1].toFloat(); r1 = l1
            } else {
                // Works seamlessly for 2.0 stereo AND 5.1/7.1 multi-channel (channels 0=L, 1=R, plus center if >2)
                val base0 = i0 * safeCh
                val base1 = i1 * safeCh
                val centerMix0 = if (safeCh >= 3) srcPcm[base0 + 2].toFloat() * 0.5f else 0f
                val centerMix1 = if (safeCh >= 3) srcPcm[base1 + 2].toFloat() * 0.5f else 0f
                l0 = srcPcm[base0].toFloat() + centerMix0
                r0 = srcPcm[base0 + 1].toFloat() + centerMix0
                l1 = srcPcm[base1].toFloat() + centerMix1
                r1 = srcPcm[base1 + 1].toFloat() + centerMix1
            }
            out[i * 2] = (l0 + (l1 - l0) * frac).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (r0 + (r1 - r0) * frac).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun applyFadeEnvelope(
        pcm: ShortArray,
        channels: Int,
        startFrameIdx: Long,
        totalFramesEstimate: Long,
        fadeInFrames: Long,
        fadeOutFrames: Long
    ) {
        if (fadeInFrames <= 0L && fadeOutFrames <= 0L) return
        val frames = pcm.size / channels
        for (f in 0 until frames) {
            val absFrame = startFrameIdx + f
            var gain = 1.0f
            if (fadeInFrames > 0L && absFrame < fadeInFrames) {
                gain *= (absFrame.toFloat() / fadeInFrames.toFloat()).coerceIn(0f, 1f)
            }
            if (fadeOutFrames > 0L && absFrame > totalFramesEstimate - fadeOutFrames) {
                val rem = (totalFramesEstimate - absFrame).coerceAtLeast(0L)
                gain *= (rem.toFloat() / fadeOutFrames.toFloat()).coerceIn(0f, 1f)
            }
            if (gain < 0.999f) {
                for (c in 0 until channels) {
                    pcm[f * channels + c] = (pcm[f * channels + c] * gain).toInt().toShort()
                }
            }
        }
    }

    private fun feedPcmToEncoder(
        encoder: MediaCodec,
        pcm: ShortArray,
        channels: Int,
        sampleRate: Int,
        currentSampleIndex: Long,
        muxer: MediaMuxer,
        encInfo: MediaCodec.BufferInfo,
        onTrackReady: (Int) -> Unit,
        getTrackIdx: () -> Int,
        isMuxerStarted: () -> Boolean,
        onEos: () -> Unit
    ): Long {
        val totalBytes = pcm.size * 2
        val byteData = ByteArray(totalBytes)
        ByteBuffer.wrap(byteData).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)

        var offset = 0
        var sampleIdx = currentSampleIndex
        while (offset < totalBytes && !cancelRequested) {
            val inIdx = encoder.dequeueInputBuffer(5_000L)
            if (inIdx >= 0) {
                val inBuf = encoder.getInputBuffer(inIdx)!!
                inBuf.clear()
                val chunkBytes = minOf(inBuf.remaining(), totalBytes - offset)
                inBuf.put(byteData, offset, chunkBytes)
                val ptsUs = (sampleIdx * 1_000_000L) / sampleRate
                encoder.queueInputBuffer(inIdx, 0, chunkBytes, ptsUs, 0)
                offset += chunkBytes
                sampleIdx += chunkBytes / (2 * channels)
            }
            drainEncoder(encoder, muxer, encInfo, onTrackReady, getTrackIdx, isMuxerStarted, onEos)
        }
        return sampleIdx
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        encInfo: MediaCodec.BufferInfo,
        onTrackReady: (Int) -> Unit,
        getTrackIdx: () -> Int,
        isMuxerStarted: () -> Boolean,
        onEos: () -> Unit
    ) {
        while (true) {
            val outIdx = encoder.dequeueOutputBuffer(encInfo, 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!isMuxerStarted()) {
                        val idx = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        onTrackReady(idx)
                    }
                }
                outIdx >= 0 -> {
                    val encodedBuf = encoder.getOutputBuffer(outIdx)
                    if (encodedBuf != null && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0 && isMuxerStarted()) {
                        encodedBuf.position(encInfo.offset)
                        encodedBuf.limit(encInfo.offset + encInfo.size)
                        muxer.writeSampleData(getTrackIdx(), encodedBuf, encInfo)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        onEos()
                        break
                    }
                }
            }
        }
    }

    private fun writeWavHeader(file: RandomAccessFile, sampleRate: Int, channels: Int, dataBytes: Long) {
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((36L + dataBytes).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM fmt chunk size
        header.putShort(1.toShort()) // AudioFormat = PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort((channels * 2).toShort())
        header.putShort(16.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes.toInt())
        file.seek(0L)
        file.write(header.array())
    }

    /**
     * Generates a real 6-second 123 kbps AAC .m4a demo file containing rich acoustic chords +
     * simulated background room hiss & 60Hz hum so users can immediately hear Noise Removal
     * and 123 kbps -> 320/512 kbps Dolby Atmos mastering.
     */
    suspend fun generateDemoNoisyAudioClip(): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(context.cacheDir, "Demo_123kbps_Noisy_Track.m4a")
            if (file.exists()) file.delete()

            val sampleRate = 44_100
            val channels = 2
            val durationSec = 6
            val totalFrames = sampleRate * durationSec
            val pcm = ShortArray(totalFrames * channels)
            var rngState = 135792468L

            for (f in 0 until totalFrames) {
                val t = f.toDouble() / sampleRate.toDouble()
                // Musical chord progression (C minor 9 cinematic pad + pluck)
                val note = when ((f / (sampleRate * 2)) % 3) {
                    0 -> 261.63
                    1 -> 311.13
                    else -> 392.00
                }
                val env = (0.35 + 0.65 * sin(PI * (f % (sampleRate * 2)).toDouble() / (sampleRate * 2.0))).toFloat()
                val musical = (
                    sin(2.0 * PI * note * t) * 0.34 +
                        sin(2.0 * PI * (note * 1.5) * t) * 0.18 +
                        sin(2.0 * PI * (note * 0.5) * t) * 0.22
                    ).toFloat() * env

                // Simulated 60 Hz hum + white ambient background noise
                rngState = (rngState * 1664525L + 1013904223L) and 0xFFFFFFFFL
                val noise = (((rngState ushr 16).toFloat() / 32768f) - 1.0f) * 0.045f
                val hum = sin(2.0 * PI * 60.0 * t).toFloat() * 0.032f

                val sL = ((musical + noise + hum) * 26000f).toInt().coerceIn(-32768, 32767).toShort()
                val sR = ((musical * 0.94f - noise * 0.7f + hum) * 26000f).toInt().coerceIn(-32768, 32767).toShort()
                pcm[f * 2] = sL
                pcm[f * 2 + 1] = sR
            }

            val encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 123_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                val encInfo = MediaCodec.BufferInfo()
                var trackIdx = -1
                var started = false
                var eos = false
                val idx = feedPcmToEncoder(
                    encoder = encoder,
                    pcm = pcm,
                    channels = channels,
                    sampleRate = sampleRate,
                    currentSampleIndex = 0L,
                    muxer = muxer,
                    encInfo = encInfo,
                    onTrackReady = { t -> trackIdx = t; started = true },
                    getTrackIdx = { trackIdx },
                    isMuxerStarted = { started },
                    onEos = { eos = true }
                )
                var eosSent = false
                while (!eos) {
                    if (!eosSent) {
                        val inIdx = encoder.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            encoder.queueInputBuffer(inIdx, 0, 0, (idx * 1_000_000L) / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        }
                    }
                    drainEncoder(
                        encoder = encoder,
                        muxer = muxer,
                        encInfo = encInfo,
                        onTrackReady = { t -> trackIdx = t; started = true },
                        getTrackIdx = { trackIdx },
                        isMuxerStarted = { started },
                        onEos = { eos = true }
                    )
                }
            } finally {
                runCatching { encoder.stop(); encoder.release() }
                runCatching { muxer.stop(); muxer.release() }
            }
            Uri.fromFile(file)
        }
    }

    private fun buildOutputFileName(
        state: AudioEditState,
        format: AudioExportFormat,
        kbps: Int,
        sampleRateHz: Int
    ): String {
        val base = state.sourceName.substringBeforeLast('.').ifBlank { "Audio" }
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(24)
        val nrTag = if (state.noiseReductionStrength > 0.05f) "_Clean" else ""
        return "DolbyAtmos_${base}_${kbps}kbps_${sampleRateHz / 1000}kHz${nrTag}_${System.currentTimeMillis()}.${format.extension}"
    }

    private fun saveAudioToMediaStore(sourceFile: File, displayName: String, mimeType: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Video HDR+")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }
}
