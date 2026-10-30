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
    private var watcher: Thread? = null

    val loaded: Boolean @Synchronized get() = handle != 0L

    /** The model, loaded if it isn't already, and how long loading took
     *  (0: it was loaded). Give it back with [release]. */
    @Synchronized
    fun acquire(context: Context, file: File): Pair<Long, Long> {
        if (handle != 0L && path != file.path) unload()
        var ms = 0L
        if (handle == 0L) {
            val t = SystemClock.elapsedRealtime()
            val copy = Device.layersToCopy(context)
            val h = if (copy == null) LlamaLib.nativeLoad(file.path) else LlamaLib.nativeLoadCopying(file.path, copy)
            require(h != 0L) { "Couldn't load ${file.name} — is the file complete?" }
            LlamaLib.nativeKeepContext(h, KEEP_CONTEXT_TOKENS)
            handle = h
            path = file.path
            ms = SystemClock.elapsedRealtime() - t
            Log.i("SummaryModel", "loaded ${file.name} in ${ms}ms" + if (copy == null) "" else ", $copy layers copied")
        }
        users++
        freeAfter = false
        return handle to ms
    }

    /** Done with it for now: it stays loaded until memory is needed. */
    @Synchronized
    fun release(context: Context) {
        users--
        if (users > 0) return
        if (freeAfter) unload() else watch(context.applicationContext)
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
        freeAfter = false
    }
}
