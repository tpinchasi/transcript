package io.github.tpinchasi.perfectspouse

import io.github.tpinchasi.calltranscripts.WhisperLib
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * A call's audio as 16kHz mono 16-bit PCM in a file, read back a piece at a
 * time. Long calls don't fit in memory as one array: 90 minutes is ~350MB
 * as floats, more than Android lets an app's Java heap grow. On disk it's
 * ~170MB, deleted once the transcript is done.
 */
class PcmFile(val file: File) : Closeable {
    companion object {
        const val RATE = AudioDecoder.SAMPLE_RATE
    }

    private val raf = RandomAccessFile(file, "rw")

    /** Length in samples. */
    var size: Int = (raf.length() / 2).toInt()
        private set

    val seconds: Double get() = size.toDouble() / RATE

    fun append(samples: FloatArray) {
        if (samples.isEmpty()) return
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort((s.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        raf.seek(size * 2L)
        raf.write(buf.array())
        size += samples.size
    }

    /** Samples [from, to). */
    fun read(from: Int, to: Int): FloatArray {
        val bytes = ByteArray((to - from) * 2)
        raf.seek(from * 2L)
        raf.readFully(bytes)
        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(to - from) { shorts.get(it) / 32768f }
    }

    /** Drops everything after the first `samples` samples. */
    fun truncate(samples: Int) {
        raf.setLength(samples * 2L)
        size = samples
    }

    /** Makes sure what's written is on disk (before saving progress that relies on it). */
    fun sync() = raf.fd.sync()

    /** Index in [from, to) at the quietest 100ms, to cut between words. */
    fun quietPoint(from: Int, to: Int): Int {
        val start = maxOf(from, 0)
        val audio = read(start, to)
        val win = RATE / 10
        var best = to
        var bestEnergy = Double.MAX_VALUE
        var i = 0
        while (i + win <= audio.size) {
            var e = 0.0
            for (j in i until i + win step 4) e += audio[j] * audio[j]
            if (e < bestEnergy) { bestEnergy = e; best = start + i + win / 2 }
            i += win / 2
        }
        return best
    }

    override fun close() = raf.close()
}

/** Writes audio at `rate` into a [PcmFile], resampling it to 16kHz as it goes. */
class PcmSink(private val pcm: PcmFile, rate: Int) : Closeable {
    private var resampler = if (rate == PcmFile.RATE) 0L else WhisperLib.nativeResamplerOpen(rate, PcmFile.RATE)

    fun write(samples: FloatArray) {
        pcm.append(if (resampler == 0L) samples else WhisperLib.nativeResample(resampler, samples, false))
    }

    /** Writes out the last few samples the resampler holds back. */
    fun flush() {
        if (resampler != 0L) pcm.append(WhisperLib.nativeResample(resampler, FloatArray(0), true))
    }

    override fun close() {
        if (resampler != 0L) WhisperLib.nativeResamplerFree(resampler)
        resampler = 0L
    }
}
