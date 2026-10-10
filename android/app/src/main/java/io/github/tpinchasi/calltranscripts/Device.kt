package io.github.tpinchasi.calltranscripts

import android.os.Build
import java.io.File

object Device {
    private fun maxFreqs(): List<Long> =
        (0 until Runtime.getRuntime().availableProcessors()).mapNotNull {
            File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").takeIf { f -> f.canRead() }
                ?.readText()?.trim()?.toLongOrNull()
        }

    /**
     * Threads for whisper.cpp: the size of the largest group of equally
     * clocked cores among the fast ones (within 70% of the fastest).
     *
     * Measured on a Galaxy S25 Ultra (2 × 4.47GHz + 6 × 3.53GHz): once the
     * phone heats up — within a minute of sustained work — the two fastest
     * cores throttle hardest (to ~1GHz) while the six others hold 1.5-2GHz,
     * and since whisper.cpp splits each step evenly across its threads, the
     * two slow ones hold everyone back. 6 threads on the 6-core group was ~2×
     * faster than 8 threads on a hot phone. It also matches the 6 cores
     * Android leaves an app that's off screen.
     */
    fun mainCores(): Int {
        val freqs = maxFreqs()
        if (freqs.isEmpty()) return (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2)
        val fastest = freqs.max()
        return freqs.filter { it >= fastest * 0.7 }.groupingBy { it }.eachCount().values.max().coerceAtLeast(2)
    }

    /** Cores this process may use right now. Android narrows this when the
     *  app isn't on screen (on the S25 Ultra: 8 → 6, without the fastest two). */
    fun allowedCores(): Int {
        val list = runCatching {
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("Cpus_allowed_list:") }
                ?.substringAfter(':')?.trim()
        }.getOrNull() ?: return Runtime.getRuntime().availableProcessors()
        return list.split(',').sumOf { part ->
            val (a, b) = part.split('-').map { it.trim().toInt() }.let { it.first() to it.last() }
            b - a + 1
        }
    }

    /** whisper.cpp threads for the next piece of work (re-checked per piece,
     *  since the allowed cores change as the app moves on/off screen). */
    fun transcriptionThreads(settings: Settings): Int =
        settings.threads.takeIf { it > 0 } ?: minOf(mainCores(), allowedCores()).coerceAtLeast(1)

    fun socName(): String =
        if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
}
