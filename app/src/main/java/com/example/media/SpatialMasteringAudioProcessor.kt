package com.example.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time PCM DSP processor used in both ExoPlayer preview and Media3 Transformer 4K export.
 * Performs Mid-Side spatial widening (Dolby Atmos-style immersive stage), low-shelf bass boost,
 * high-shelf presence clarity, and soft-knee peak limiting.
 */
@UnstableApi
class SpatialMasteringAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var spatialWidth: Float = 0.85f // 0f = normal, 1f = wide spatial stage

    @Volatile
    var bassBoostDb: Float = 4.0f // -6..9 dB

    @Volatile
    var clarityDb: Float = 3.5f // -6..9 dB

    @Volatile
    var masterGainDb: Float = 1.5f // -12..9 dB

    @Volatile
    var enabled: Boolean = true

    // One-pole low-pass and high-pass state per channel (up to 8 channels for 7.1 surround)
    private val lowState = FloatArray(8)
    private val highPrevInput = FloatArray(8)
    private val highState = FloatArray(8)

    // Simple short delay buffer for stereo/spatial ambience cross-feed
    private val delaySize = 512
    private val delayLeft = FloatArray(delaySize)
    private val delayRight = FloatArray(delaySize)
    private var delayIndex = 0

    // Pre-allocated scratch frame buffer & cached filter constants (0 allocations inside queueInput)
    private val workSamples = FloatArray(8)
    private var cachedSampleRate = 48000f
    private var cachedLowAlpha = 0.015f
    private var cachedHighAlpha = 0.69f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioFormat.NOT_SET
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000).toFloat()
        cachedSampleRate = sr
        cachedLowAlpha = (1f - kotlin.math.exp((-2.0 * PI * 115.0 / sr).toFloat()))
        val rcHigh = 1f / (2f * PI.toFloat() * 3400f)
        val dt = 1f / sr
        cachedHighAlpha = rcHigh / (rcHigh + dt)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val outBuffer = replaceOutputBuffer(remaining)
        if (!enabled ||
            (spatialWidth <= 0.01f &&
                kotlin.math.abs(bassBoostDb) <= 0.1f &&
                kotlin.math.abs(clarityDb) <= 0.1f &&
                kotlin.math.abs(masterGainDb) <= 0.1f)
        ) {
            outBuffer.put(inputBuffer)
            outBuffer.flip()
            return
        }

        val channels = inputAudioFormat.channelCount.coerceIn(1, 8)
        val lowAlpha = cachedLowAlpha
        val highAlpha = cachedHighAlpha

        val bassLinearGain = dbToLinear(bassBoostDb) - 1f
        val clarityLinearGain = dbToLinear(clarityDb) - 1f
        val masterGain = dbToLinear(masterGainDb)

        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
            val frameCount = remaining / (2 * channels)
            for (f in 0 until frameCount) {
                for (c in 0 until channels) {
                    val sample = inputBuffer.short.toFloat() / 32768f
                    workSamples[c] = processChannelFilter(
                        channel = c,
                        sample = sample,
                        lowAlpha = lowAlpha,
                        highAlpha = highAlpha,
                        bassLinearGain = bassLinearGain,
                        clarityLinearGain = clarityLinearGain
                    )
                }
                applySpatialStage(workSamples, channels, spatialWidth)
                for (c in 0 until channels) {
                    val boosted = softLimit(workSamples[c] * masterGain)
                    val pcm16 = (boosted * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    outBuffer.putShort(pcm16)
                }
            }
        } else {
            val frameCount = remaining / (4 * channels)
            for (f in 0 until frameCount) {
                for (c in 0 until channels) {
                    val sample = inputBuffer.float
                    workSamples[c] = processChannelFilter(
                        channel = c,
                        sample = sample,
                        lowAlpha = lowAlpha,
                        highAlpha = highAlpha,
                        bassLinearGain = bassLinearGain,
                        clarityLinearGain = clarityLinearGain
                    )
                }
                applySpatialStage(workSamples, channels, spatialWidth)
                for (c in 0 until channels) {
                    val boosted = softLimit(workSamples[c] * masterGain)
                    outBuffer.putFloat(boosted)
                }
            }
        }

        outBuffer.flip()
    }

    private fun processChannelFilter(
        channel: Int,
        sample: Float,
        lowAlpha: Float,
        highAlpha: Float,
        bassLinearGain: Float,
        clarityLinearGain: Float
    ): Float {
        val low = lowState[channel] + lowAlpha * (sample - lowState[channel])
        lowState[channel] = low

        val high = highAlpha * (highState[channel] + sample - highPrevInput[channel])
        highPrevInput[channel] = sample
        highState[channel] = high

        return sample + (low * bassLinearGain) + (high * clarityLinearGain)
    }

    private fun applySpatialStage(samples: FloatArray, channels: Int, width: Float) {
        if (channels < 2 || width <= 0.01f) return
        val left = samples[0]
        val right = samples[1]

        // Mid-Side stereo widening + subtle spatial reflection cross-feed
        val mid = 0.5f * (left + right)
        val side = 0.5f * (left - right) * (1f + width * 0.65f)

        val delayedL = delayLeft[delayIndex]
        val delayedR = delayRight[delayIndex]
        delayLeft[delayIndex] = left
        delayRight[delayIndex] = right
        delayIndex = (delayIndex + 1) % delaySize

        val ambienceCross = width * 0.08f
        samples[0] = mid + side + (delayedR - delayedL) * ambienceCross
        samples[1] = mid - side + (delayedL - delayedR) * ambienceCross
    }

    private fun softLimit(x: Float): Float {
        return if (kotlin.math.abs(x) <= 0.85f) x else tanh(x.toDouble()).toFloat()
    }

    private fun dbToLinear(db: Float): Float = 10.0.pow((db / 20.0)).toFloat()

    override fun onFlush() {
        lowState.fill(0f)
        highPrevInput.fill(0f)
        highState.fill(0f)
        delayLeft.fill(0f)
        delayRight.fill(0f)
        delayIndex = 0
    }

    override fun onReset() {
        onFlush()
    }
}
