package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.tpinchasi.calltranscripts.llama.LlamaLib
import java.io.File

/**
 * The summary model, kept loaded between jobs until memory is needed
 * (ROADMAP.md §8). Loading it takes 5–12s on the S25 Ultra (a 4.2GB file,
 * whose layers llama.cpp copies into the CPU's own layout as it loads), so
 * after a job it stays loaded with no time limit; while it's idle, [watch]
 * checks free memory every few seconds and frees it under 1.5GB
 * ([Device.memoryLow]). The app checks for itself: since Android 14 apps
 * aren't told that memory is running low (TRIM_MEMORY_RUNNING_LOW isn't
 * sent). It's also freed before a call is transcribed while it's going on,
 * before the speech model loads where memory is tight (Pipeline), and
 * when everything is stopped.
 *
 * On a phone with under 9GB, only some of its layers are copied
 * ([Device.layersToCopy]); the rest are read from the file, which Android
 * can drop rather than kill other apps.
 *
 * On the Snapdragon NPU where it can be (Npu): all its layers, or on a phone
 * short of memory as many as would be copied (28 of 42 on the NPU read
 * 2.4x faster than none, with the same answers; S25 Ultra, 4.11.2026).
 */
object SummaryModel {
    private const val WATCH_MS = 5_000L
    /** Turns of up to this context keep it between them (llama_jni): the
     *  voice button's questions about misheard words (Misheard), a dozen
     *  that start the same, read only where they differ. A summary's 8192
     *  isn't kept: it would hold its memory between summaries. */
    private const val KEEP_CONTEXT_TOKENS = 2048

    private var handle = 0L
    private var path: String? = null
    private var users = 0
    /** Free it once the job using it is done ([freeWhenIdle]). */
    private var freeAfter = false
    /** A step failed on it ([broken]): not used again, loaded afresh once no one is using it. */
    private var broken = false
    private var watcher: Thread? = null

    val loaded: Boolean @Synchronized get() = handle != 0L

    /** Loaded on the NPU (all its layers, or some): its memory there can't be given back to Android. */
    @Volatile var onNpu = false
        private set

    /** All its layers on the NPU (Device.limit). */
    @Volatile var allOnNpu = false
        private set

    /** The model, loaded if it isn't already, and how long loading took
     *  (0: it was loaded). Give it back with [release]. */
    @Synchronized
    fun acquire(context: Context, file: File): Pair<Long, Long> {
        if (handle != 0L && (path != file.path || (broken && users == 0))) unload()
        var ms = 0L
        if (handle == 0L) ms = load(context, file)
        users++
        freeAfter = false
        return handle to ms
    }

    /**
     * A step on it failed (EngineFailure: the NPU couldn't take it) for the
     * one using it: freed and loaded again — on the NPU, or on the CPU if
     * Npu.stepFailed said so — and the new handle returned. Null if others
     * are using it too: then it's only marked [broken], and the step fails.
     */
    @Synchronized
    fun reload(context: Context, file: File): Long? {
        if (users != 1) {
            broken = true
            return null
        }
        unload()
        load(context, file)
        return handle
    }

    /** A step failed on it (EngineFailure): freed once no one is using it, and loaded afresh after. */
    @Synchronized
    fun broken() {
        broken = true
        if (users == 0) unload()
    }

    /** Loads it (it isn't loaded); returns how long it took. */
    private fun load(context: Context, file: File): Long {
        val t = SystemClock.elapsedRealtime()
        val copy = Device.layersToCopy(context)
        val npuLayers = npuLayers(context, copy)
        val npuHandle = if (npuLayers == 0) 0L else Npu.guarded(context, Npu.Engine.GEMMA) { LlamaLib.nativeLoad(file.path, npuLayers) }
            .also { if (it == 0L) Npu.failed(context, Npu.Engine.GEMMA, "loading on the NPU failed") }
        val h = npuHandle.takeIf { it != 0L }
            ?: if (copy == null) LlamaLib.nativeLoad(file.path, 0) else LlamaLib.nativeLoadCopying(file.path, copy)
        require(h != 0L) { "Couldn't load ${file.name} — is the file complete?" }
        LlamaLib.nativeKeepContext(h, KEEP_CONTEXT_TOKENS)
        handle = h
        path = file.path
        onNpu = npuHandle != 0L
        allOnNpu = onNpu && npuLayers == LlamaLib.ALL_LAYERS
        val ms = SystemClock.elapsedRealtime() - t
        val where = when {
            npuHandle == 0L -> "on the CPU" + (copy?.let { ", $it layers copied" } ?: "")
            npuLayers == LlamaLib.ALL_LAYERS -> "on the NPU"
            else -> "$npuLayers layers on the NPU"
        }
        Log.i("SummaryModel", "loaded ${file.name} in ${ms}ms, $where")
        Trail.note(context, "summary model loaded in ${ms / 1000}s, $where (${"%.1f".format(Device.freeGb(context))} GB free)")
        return ms
    }

    /** How many layers go on the NPU (Npu); 0: none, the CPU. `copy`: as Device.layersToCopy. */
    private fun npuLayers(context: Context, copy: Int?): Int {
        if (copy == 0 || !Npu.forLoad(context, Npu.Engine.GEMMA)) return 0
        val there = Npu.guarded(context, Npu.Engine.GEMMA) { LlamaLib.nativeNpu() != null }
        Npu.found(context, Npu.Engine.GEMMA, there)
        return if (!there) 0 else copy ?: LlamaLib.ALL_LAYERS
    }

    /** Done with it for now: it stays loaded until memory is needed. */
    @Synchronized
    fun release(context: Context) {
        users--
        if (users > 0) return
        if (freeAfter || broken) unload() else watch(context.applicationContext)
    }

    /** Frees it, unless a summary is using it. */
    @Synchronized
    fun freeIfIdle() {
        if (users == 0) unload()
    }

    /** Frees it now, or once the summary using it is done. */
    @Synchronized
    fun freeWhenIdle() {
        if (users == 0) unload() else freeAfter = true
    }

    /** While it's loaded: under 1.5GB free and idle, free it. */
    private fun watch(context: Context) {
        if (watcher != null) return
        watcher = Thread({
            while (true) {
                try {
                    Thread.sleep(WATCH_MS)
                } catch (e: InterruptedException) {
                }
                synchronized(this) {
                    if (handle != 0L && users == 0 && Device.memoryLow(context)) {
                        Log.i("SummaryModel", "memory is needed")
                        unload()
                    }
                    if (handle == 0L) {
                        watcher = null
                        return@Thread
                    }
                }
            }
        }, "SummaryModel memory").apply {
            isDaemon = true
            start()
        }
    }

    private fun unload() {
        if (handle != 0L) {
            LlamaLib.nativeFree(handle)
            Log.i("SummaryModel", "freed")
        }
        handle = 0L
        path = null
        onNpu = false
        allOnNpu = false
        freeAfter = false
        broken = false
    }
}
