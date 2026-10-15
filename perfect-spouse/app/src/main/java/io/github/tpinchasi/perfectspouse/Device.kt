package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File

object Device {
    /** The phone's cores: 8 on the S25 Ultra. */
    fun cores(): Int = Runtime.getRuntime().availableProcessors()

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

    /**
     * Threads for the models (whisper.cpp, the summary model) on new calls
     * and messages: three quarters of the cores, as many as this process may
     * use now (re-checked per piece: Android narrows them off screen). 6 on
     * the S25 Ultra, its six 3.53GHz cores: its two fastest throttle hardest
     * once it's warm, and since whisper.cpp splits each step evenly, 6 threads
     * were ~2× faster than 8 on a hot phone; off screen Android leaves it
     * those six anyway.
     */
    fun threads(): Int = minOf((cores() * 3 / 4).coerceAtLeast(1), allowedCores()).coerceAtLeast(1)

    /** [threads], or [gentleThreads] while [gentle]. */
    fun transcriptionThreads(): Int = limit(threads())

    /**
     * What was brought in from before someone was added (CatchUp) runs on a
     * quarter of the cores (2 on the S25 Ultra), with a pause after each call
     * and while the phone is warm (TranscribeService): 25 calls at full speed
     * kept an S25 Ultra scorching hot for two hours (14.10.2026). Slower, but
     * it isn't awaited.
     */
    fun gentleThreads(): Int = (cores() / 4).coerceAtLeast(1)

    /** TranscribeService's worker, while it works on something from before;
     *  null otherwise, or once something new came (it then finishes at full
     *  speed, so the new one isn't kept waiting). Only that thread is held
     *  back: a voice reminder meanwhile isn't. */
    @Volatile var gentleThread: Thread? = null

    /** The work on this thread is from before, to be done gently. */
    val gentle: Boolean get() = gentleThread.let { it != null && it === Thread.currentThread() }

    /** `threads`, or fewer while [gentle]. */
    fun limit(threads: Int): Int = if (gentle) minOf(threads, gentleThreads()) else threads

    /** Warm enough to wait before more background work: Android says the
     *  phone is heating up, or the battery is at 39°C (37.5°C to stop
     *  waiting, once waiting). The S25 Ultra sits at 34°C, 38°C charging. */
    fun hot(context: Context, waiting: Boolean): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_LIGHT) return true
        val tenths = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        return tenths >= if (waiting) 375 else 390
    }

    fun socName(): String =
        if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
}
