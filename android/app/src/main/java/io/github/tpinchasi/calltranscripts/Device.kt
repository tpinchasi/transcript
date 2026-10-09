package io.github.tpinchasi.calltranscripts

import android.os.Build
import java.io.File

object Device {
    /** Number of non-efficiency cores: whisper.cpp runs fastest with one
     *  thread per performance core (efficiency cores slow it down). A core
     *  counts if it clocks within 70% of the fastest: that skips the small
     *  cores of a 1+3+4 chip, but keeps all 8 on a chip like the Galaxy S25's
     *  (2 prime + 6 performance cores, no efficiency cores). */
    fun performanceCores(): Int {
        val freqs = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull {
            File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").takeIf { f -> f.canRead() }
                ?.readText()?.trim()?.toLongOrNull()
        }
        if (freqs.isEmpty()) return (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2)
        val fastest = freqs.max()
        return freqs.count { it >= fastest * 0.7 }.coerceAtLeast(2)
    }

    fun socName(): String =
        if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
}
