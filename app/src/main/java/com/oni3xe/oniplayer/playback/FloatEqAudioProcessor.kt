package com.oni3xe.oniplayer.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.oni3xe.oniplayer.data.EqCurve
import java.nio.ByteBuffer

/**
 * In-process 32-bit IEEE float Media3 AudioProcessor for OniPlayer.
 *
 * - Runs at the exact source sample rate and channel count (zero resampling).
 * - Accepts 16-bit, 24-bit, 32-bit integer PCM and 32-bit float PCM, outputting 32-bit float PCM
 *   so 24-bit FLAC/ALAC audio is never truncated to 16-bit.
 * - When EQ is off/flat and ReplayGain is off/0 dB, [HeadroomPlan.bypassed] is true: float inputs
 *   are copied bit-for-bit untouched and integer PCM is losslessly widened to float with zero DSP.
 * - When active, applies automatic headroom preamp (-maxPositiveBoost + peak-safe ReplayGain),
 *   10-band Double-precision RBJ peaking biquads, and a transparent last-resort soft limiter.
 */
@OptIn(UnstableApi::class)
class FloatEqAudioProcessor : BaseAudioProcessor() {

    data class Config(
        val curve: List<Float> = EqCurve.flat(),
        val eqEnabled: Boolean = false,
        val replayGainDb: Float = 0f,
        val replayGainPeak: Float? = null,
        val replayGainEnabled: Boolean = false,
        val plan: HeadroomPlan = EqHeadroom.compute(EqCurve.flat(), eqEnabled = false),
        val version: Long = 0L,
    )

    @Volatile
    private var desired = Config()
    private var appliedVersion = -1L
    private var dsp: FloatEqDsp? = null
    private var workBuf = FloatArray(0)

    fun updateConfig(
        curve: List<Float>,
        eqEnabled: Boolean,
        replayGainDb: Float,
        replayGainPeak: Float?,
        replayGainEnabled: Boolean,
    ): HeadroomPlan {
        val plan = EqHeadroom.compute(curve, eqEnabled, replayGainDb, replayGainPeak, replayGainEnabled)
        val nextVersion = desired.version + 1L
        desired = Config(
            curve = curve.toList(),
            eqEnabled = eqEnabled,
            replayGainDb = replayGainDb,
            replayGainPeak = replayGainPeak,
            replayGainEnabled = replayGainEnabled,
            plan = plan,
            version = nextVersion,
        )
        return plan
    }

    fun currentPlan(): HeadroomPlan = desired.plan

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val enc = inputAudioFormat.encoding
        val supported = enc == C.ENCODING_PCM_FLOAT ||
            enc == C.ENCODING_PCM_16BIT ||
            enc == C.ENCODING_PCM_24BIT ||
            enc == C.ENCODING_PCM_24BIT_BIG_ENDIAN ||
            enc == C.ENCODING_PCM_32BIT ||
            enc == C.ENCODING_PCM_32BIT_BIG_ENDIAN
        if (!supported) throw UnhandledAudioFormatException(inputAudioFormat)
        dsp = FloatEqDsp(inputAudioFormat.channelCount, inputAudioFormat.sampleRate)
        appliedVersion = -1L
        return AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val cfg = desired
        val enc = inputAudioFormat.encoding

        // Bit-transparent fast path: float input with bypassed DSP -> verbatim byte copy.
        if (cfg.plan.bypassed && enc == C.ENCODING_PCM_FLOAT) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val sampleCount = sampleCountFor(enc, remaining)
        if (sampleCount <= 0) return
        if (workBuf.size < sampleCount) workBuf = FloatArray(sampleCount)

        readSamplesToFloat(inputBuffer, enc, workBuf, sampleCount)

        if (!cfg.plan.bypassed) {
            val engine = dsp ?: FloatEqDsp(inputAudioFormat.channelCount, inputAudioFormat.sampleRate).also { dsp = it }
            if (appliedVersion != cfg.version) {
                engine.update(cfg.curve, cfg.plan)
                appliedVersion = cfg.version
            }
            engine.processInterleaved(workBuf, sampleCount)
        }

        val out = replaceOutputBuffer(sampleCount * 4)
        for (i in 0 until sampleCount) {
            out.putFloat(workBuf[i])
        }
        out.flip()
    }

    @Suppress("DEPRECATION")
    override fun onFlush() {
        dsp?.reset()
    }

    override fun onReset() {
        dsp = null
        appliedVersion = -1L
        workBuf = FloatArray(0)
    }

    private fun sampleCountFor(encoding: Int, bytes: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> bytes / 2
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> bytes / 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> bytes / 4
        else -> 0
    }

    private fun readSamplesToFloat(src: ByteBuffer, encoding: Int, dst: FloatArray, count: Int) {
        when (encoding) {
            C.ENCODING_PCM_FLOAT -> {
                for (i in 0 until count) dst[i] = src.float
            }
            C.ENCODING_PCM_16BIT -> {
                for (i in 0 until count) dst[i] = src.short.toFloat() * INV_16
            }
            C.ENCODING_PCM_24BIT -> {
                for (i in 0 until count) {
                    val b0 = src.get().toInt() and 0xFF
                    val b1 = src.get().toInt() and 0xFF
                    val b2 = src.get().toInt() // signed high byte
                    val v = (b2 shl 16) or (b1 shl 8) or b0
                    dst[i] = v.toFloat() * INV_24
                }
            }
            C.ENCODING_PCM_24BIT_BIG_ENDIAN -> {
                for (i in 0 until count) {
                    val b2 = src.get().toInt() // signed high byte
                    val b1 = src.get().toInt() and 0xFF
                    val b0 = src.get().toInt() and 0xFF
                    val v = (b2 shl 16) or (b1 shl 8) or b0
                    dst[i] = v.toFloat() * INV_24
                }
            }
            C.ENCODING_PCM_32BIT -> {
                for (i in 0 until count) {
                    dst[i] = (src.int.toDouble() * INV_32).toFloat()
                }
            }
            C.ENCODING_PCM_32BIT_BIG_ENDIAN -> {
                for (i in 0 until count) {
                    val b3 = src.get().toInt()
                    val b2 = src.get().toInt() and 0xFF
                    val b1 = src.get().toInt() and 0xFF
                    val b0 = src.get().toInt() and 0xFF
                    val v = (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
                    dst[i] = (v.toDouble() * INV_32).toFloat()
                }
            }
        }
    }

    companion object {
        private const val INV_16 = 1f / 32768f
        private const val INV_24 = 1f / 8388608f
        private const val INV_32 = 1.0 / 2147483648.0
    }
}
