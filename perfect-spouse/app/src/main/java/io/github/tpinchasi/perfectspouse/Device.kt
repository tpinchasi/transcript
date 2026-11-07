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
     * Threads for whisper.cpp on new calls and messages: three quarters of
     * the cores, as many as this process may use now (re-checked per piece:
     * Android narrows them off screen). 6 on the S25 Ultra, its six 3.53GHz
     * cores: its two fastest throttle hardest once it's warm, and since
     * whisper.cpp splits each step evenly, 6 threads were ~2× faster than 8
     * on a hot phone; off screen Android leaves it those six anyway. Half the
     * cores were slower there: 9.2s to encode 30 seconds instead of 6.5s
     * (17.10.2026). The summary model has its own, [summaryThreads].
     */
    fun threads(): Int = minOf((cores() * 3 / 4).coerceAtLeast(1), allowedCores()).coerceAtLeast(1)

    /**
     * Threads for the summary model (and reading pictures with it): half the
     * cores, as many as this process may use now. 5 on the S24, 4 on the S25
     * Ultra (17.10.2026, ROADMAP.md §8). The S24's Exynos 2400 has 6 fast
     * cores and 4 slow ones, and llama.cpp splits each step evenly, so with 7
     * threads one was on a slow core: with 5, reading was 27% faster and
     * writing twice as fast. On the S25 Ultra, 4 instead of 6 cost about 6
     * seconds a summary.
     */
    fun summaryThreads(): Int = minOf((cores() / 2).coerceAtLeast(1), allowedCores()).coerceAtLeast(1)

    /**
     * Threads for the summary model on what the user waits for, and is short:
     * the voice button's misheard words and its task. Three quarters of the
     * cores, as for whisper, but only the fast ones: 6 on the S25 Ultra
     * (reading 10% faster than with 4), 6 on the S24, without its 4 slow
     * cores (asked for, 30.10.2026).
     */
    fun voiceThreads(): Int = minOf(threads(), fastCores()).coerceAtLeast(1)

    /** Cores at least 70% as fast as the fastest: all 8 on the S25 Ultra
     *  (4.47 and 3.53GHz), 6 of 10 on the S24 (its 1.96GHz ones aren't). */
    fun fastCores(): Int = runCatching {
        fastCores((0 until cores()).map { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toLong() })
    }.getOrDefault(cores())

    internal fun fastCores(maxFreqs: List<Long>): Int {
        val top = maxFreqs.maxOrNull() ?: return 1
        return maxFreqs.count { it * 10 >= top * 7 }.coerceAtLeast(1)
    }

    /** [threads], or [gentleThreads] while [gentle]. */
    fun transcriptionThreads(): Int = limit(threads())

    /**
     * Whisper with its encoder on the NPU: the CPU only decodes, so 4
     * threads, gentle or not — on the S25 Ultra a 4:40 call took 42s at 6,
     * 47s at 4 and 66s at 2 (5.11.2026); gentle's 2 cost a third more for
     * little heat saved. Power saving still holds it back.
     */
    fun npuTranscriptionThreads(): Int =
        if (powerSaving()) minOf(NPU_WHISPER_THREADS, gentleThreads()) else minOf(NPU_WHISPER_THREADS, allowedCores()).coerceAtLeast(1)

    private const val NPU_WHISPER_THREADS = 4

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

    /** `threads`, or fewer while [gentle] or in power saving. */
    fun limit(threads: Int): Int = if (gentle || powerSaving()) minOf(threads, gentleThreads()) else threads

    /** As [limit], for the summary model: all on the NPU, not fewer while [gentle] — the NPU does the
     *  work, and held to 2 threads the CPU's small part took a call's summary from 21s to 38s (S25 Ultra,
     *  5.11.2026). Power saving still holds it back (the user's own choice). */
    fun limit(threads: Int, allOnNpu: Boolean): Int = if (allOnNpu && !powerSaving()) threads else limit(threads)

    /** Whether the phone is in power saving, once [watch] gave a way to tell. */
    @Volatile internal var saving: () -> Boolean = { false }

    /** Lets [limit] see power saving: from the app's and the service's start. */
    fun watch(context: Context) {
        val pm = context.applicationContext.getSystemService(PowerManager::class.java)
        saving = { pm.isPowerSaveMode }
    }

    /**
     * The phone is in power saving: everything gets a quarter of the cores,
     * as work from before does, new calls and messages too (asked for,
     * 16.10.2026). Checked at each piece, so turning it on or off mid-job
     * counts from the next one.
     */
    fun powerSaving(): Boolean = runCatching { saving() }.getOrDefault(false)

    /** Warm enough to wait before more background work: Android says the
     *  phone is moderately warm (where it starts slowing it down), or the
     *  battery is at 41°C (39.5°C to stop waiting, once waiting). The S25
     *  Ultra sits at 34°C, 38°C charging. Until 0.9.42 it waited from
     *  Android's first level and a 39°C battery: on the S25 Ultra that's a
     *  40°C surface, which didn't feel hot (the user, 5.11.2026), and most
     *  of the work is on the NPU by now, which stays cooler. */
    fun hot(context: Context, waiting: Boolean): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) return true
        val tenths = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        return tenths >= if (waiting) 395 else 410
    }

    /**
     * Too little memory to hold the summary model and the speech model
     * together: a phone with under 9GB (an 8GB S24 reports about 7.5), or
     * under 1.5GB free now. The S25 Ultra (12GB, reporting 11.4) keeps
     * both, saving a reload (7–10s); with the summary model loaded it has
     * about 2.7GB free, so a 3GB line would have freed it every time.
     */
    fun memoryTight(context: Context): Boolean {
        val info = memory(context)
        return info.totalMem < 9 * GB || info.availMem < LOW
    }

    /** Whether `bytes` more would still leave 1.5GB free. */
    fun roomFor(context: Context, bytes: Long): Boolean = memory(context).availMem - bytes >= LOW

    /** Under 1.5GB free now: the kept summary model is freed (SummaryModel). */
    fun memoryLow(context: Context): Boolean = memory(context).availMem < LOW

    /** Memory free now, in GB: for the trail (Android stopped the app for memory right after the summary
     *  model loaded on the NPU, an S25 Ultra, 5–7.11.2026). */
    fun freeGb(context: Context): Double = memory(context).availMem / 1e9

    /** How many of the summary model's layers to copy as it loads (null: all); see [layersToCopy]. */
    fun layersToCopy(context: Context): Int? = memory(context).let { layersToCopy(it.totalMem, it.availMem) }

    /**
     * Under 9GB (an 8GB phone), as many of the summary model's 42 layers as
     * free memory allows, up to 28; the rest are read from the file (ROADMAP.md
     * §8). On the S24, copying all 42 left 1GB free and Android killed the
     * wallpaper and the home screen; 28, from 2.7GB free, never fell below
     * 2.15GB and killed nothing on screen. So: 28 from 2.7GB free, none at
     * 1.75GB (the 1.5GB the kept model is freed at, and what it needs
     * besides its layers), in proportion between. With more memory, all.
     */
    internal fun layersToCopy(totalMem: Long, availMem: Long): Int? {
        if (totalMem >= 9 * GB) return null
        val mb = availMem / MB
        return ((mb - NONE_MB) * MAX_LAYERS / (ALL_MB - NONE_MB)).coerceIn(0, MAX_LAYERS.toLong()).toInt()
    }

    private const val MB = 1024L * 1024
    private const val GB = 1024 * MB
    private const val LOW = 3 * GB / 2
    private const val MAX_LAYERS = 28
    private const val ALL_MB = 2700L
    private const val NONE_MB = 1800L

    private fun memory(context: Context) = android.app.ActivityManager.MemoryInfo().also {
        context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it)
    }

    fun socName(): String =
        if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
}
