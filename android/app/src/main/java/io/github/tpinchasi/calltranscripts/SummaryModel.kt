package io.github.tpinchasi.calltranscripts

import android.os.SystemClock
import android.util.Log
import io.github.tpinchasi.calltranscripts.llama.LlamaLib
import java.io.File

/**
 * The summary model, kept loaded between summaries. Loading it is a big
 * part of a short summary's wait (a 5GB file, whose weights llama.cpp also
 * rearranges for the CPU as it loads), so after a summary it stays loaded
 * for Settings.keepModelMinutes, while TranscribeService waits for more
 * work. It's freed when that time is up, when memory runs low, and before
 * a call is transcribed while it's going on.
 */
object SummaryModel {
    private var handle = 0L
    private var path: String? = null
    private var users = 0

    /** Until when to keep it loaded (wall clock, ms). */
    @Volatile var keepUntil = 0L

    val loaded: Boolean @Synchronized get() = handle != 0L

    /** The model, loaded if it isn't already, and how long loading took
     *  (0: it was loaded). Give it back with [release]. */
    @Synchronized
    fun acquire(file: File): Pair<Long, Long> {
        if (handle != 0L && path != file.path) unload()
        var ms = 0L
        if (handle == 0L) {
            val t = SystemClock.elapsedRealtime()
            val h = LlamaLib.nativeLoad(file.path, 0)
            require(h != 0L) { "Couldn't load ${file.name} — is the file complete?" }
            handle = h
            path = file.path
            ms = SystemClock.elapsedRealtime() - t
            Log.i("SummaryModel", "loaded ${file.name} in ${ms}ms")
        }
        users++
        return handle to ms
    }

    /** Done with it for now: keep it loaded for `keepMs` more. */
    @Synchronized
    fun release(keepMs: Long) {
        users--
        keepUntil = System.currentTimeMillis() + keepMs
        if (keepMs <= 0) freeIfIdle()
    }

    /** Whether it's loaded and meant to stay so for now. */
    fun warm(): Boolean = loaded && System.currentTimeMillis() < keepUntil

    /** Frees it, unless a summary is using it. */
    @Synchronized
    fun freeIfIdle() {
        if (users == 0) unload()
    }

    private fun unload() {
        if (handle != 0L) {
            LlamaLib.nativeFree(handle)
            Log.i("SummaryModel", "freed")
        }
        handle = 0L
        path = null
        keepUntil = 0L
    }
}
