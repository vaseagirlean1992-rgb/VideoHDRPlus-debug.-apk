package com.example.media

import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.Closeable
import java.io.OutputStream

/**
 * Pure-Java Android-safe MP3 (MPEG-1 Layer III) encoder backed by jump3r (`de.sciss.jump3r.mp3.*`),
 * avoiding `de.sciss.jump3r.lowlevel.LameEncoder` which depends on desktop `javax.sound.sampled`.
 * Encodes stereo PCM-16 processed by [SpatialMasteringAudioProcessor] (Dolby Atmos 3D + Noise Removal)
 * in Joint Stereo at up to 320 kbps CBR.
 */
class Mp3AtmosEncoder(
    sampleRateHz: Int,
    bitrateKbps: Int = 320,
    channels: Int = 2,
    quality: Int = 2
) : Closeable {

    private val lame = Lame()
    private val gfp: LameGlobalFlags
    private var closed = false
    private var finished = false

    private var leftBuf = IntArray(4096)
    private var rightBuf = IntArray(4096)
    private var mp3OutBuf = ByteArray(16384)

    init {
        val safeRate = when (sampleRateHz) {
            32_000, 44_100, 48_000 -> sampleRateHz
            else -> 48_000
        }
        val safeBitrate = bitrateKbps.coerceIn(128, 320)
        val safeChannels = channels.coerceIn(1, 2)

        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val parse = Parse()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        parse.setModules(ver, id3, p)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        gfp = lame.lame_init()
        gfp.num_channels = safeChannels
        gfp.in_samplerate = safeRate
        gfp.out_samplerate = safeRate
        gfp.mode = if (safeChannels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        gfp.brate = safeBitrate
        gfp.quality = quality.coerceIn(0, 9)

        id3.id3tag_init(gfp)
        gfp.write_id3tag_automatic = false
        gfp.findReplayGain = false

        val rc = lame.lame_init_params(gfp)
        require(rc >= 0) { "Inițializarea encoderului MP3 a eșuat (cod $rc)." }
    }

    /**
     * Encodes interleaved stereo PCM-16 samples (or mono if `channels == 1`) into MP3 frames
     * and writes them directly to [out].
     */
    fun encodePcm16(pcm: ShortArray, sampleCount: Int = pcm.size, out: OutputStream) {
        if (closed || finished || sampleCount <= 0) return
        val channels = gfp.num_channels.coerceIn(1, 2)
        val frames = sampleCount / channels
        if (frames <= 0) return

        if (leftBuf.size < frames) {
            leftBuf = IntArray(frames)
            rightBuf = IntArray(frames)
        }
        val neededOutBytes = (frames * 2 + 8192).coerceAtLeast(16384)
        if (mp3OutBuf.size < neededOutBytes) {
            mp3OutBuf = ByteArray(neededOutBytes)
        }

        if (channels == 2) {
            for (i in 0 until frames) {
                leftBuf[i] = pcm[i * 2].toInt() shl 16
                rightBuf[i] = pcm[i * 2 + 1].toInt() shl 16
            }
        } else {
            for (i in 0 until frames) {
                val s = pcm[i].toInt() shl 16
                leftBuf[i] = s
                rightBuf[i] = s
            }
        }

        val written = lame.lame_encode_buffer_int(
            gfp,
            leftBuf,
            rightBuf,
            frames,
            mp3OutBuf,
            0,
            mp3OutBuf.size
        )
        if (written < 0) {
            throw IllegalStateException("Eroare codare MP3 (cod $written).")
        }
        if (written > 0) {
            out.write(mp3OutBuf, 0, written)
        }
    }

    /**
     * Flushes trailing MP3 bit-reservoir frames to [out].
     */
    fun finish(out: OutputStream) {
        if (closed || finished) return
        finished = true
        val flushBuf = if (mp3OutBuf.size >= 16384) mp3OutBuf else ByteArray(16384)
        val flushed = lame.lame_encode_flush(gfp, flushBuf, 0, flushBuf.size)
        if (flushed > 0) {
            out.write(flushBuf, 0, flushed)
        }
        out.flush()
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { lame.lame_close(gfp) }
    }
}
