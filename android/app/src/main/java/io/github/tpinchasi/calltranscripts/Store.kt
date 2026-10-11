package io.github.tpinchasi.calltranscripts

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Transcripts are stored as <recording file name>.json in app storage
 *  (keyed by file name, which survives media rescans; MediaStore ids don't).
 *  A failed run leaves <name>.error so auto-transcribe doesn't retry it forever. */
object Store {
    private fun dir(context: Context) = File(context.filesDir, "transcripts").apply { mkdirs() }
    private fun json(context: Context, r: Recording) = File(dir(context), r.fileName + ".json")
    private fun error(context: Context, r: Recording) = File(dir(context), r.fileName + ".error")

    fun has(context: Context, r: Recording) = json(context, r).let { it.exists() && it.length() > 0 }

    /** Null if there's no transcript — or an unreadable one (e.g. cut short by
     *  a crash), which is then treated as not transcribed rather than crashing. */
    fun load(context: Context, r: Recording): Transcript? {
        val f = json(context, r).takeIf { it.exists() } ?: return null
        return try {
            Transcript.fromJson(JSONObject(f.readText()))
        } catch (e: Exception) {
            Log.w("Store", "unreadable transcript ${f.name}", e)
            null
        }
    }

    /** Writes via a temp file that is flushed to disk before it replaces the
     *  old one, so a crash or power loss leaves the old or new version, never
     *  an empty file. */
    fun save(context: Context, r: Recording, t: Transcript) {
        val tmp = File(dir(context), r.fileName + ".json.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(t.toJson().toString(1).toByteArray())
            out.fd.sync()
        }
        tmp.renameTo(json(context, r))
        error(context, r).delete()
        attempts(context, r).delete()
    }

    fun saveError(context: Context, r: Recording, message: String) = error(context, r).writeText(message)

    // Attempts cut short: <name>.attempts counts runs on a recording that
    // never finished — the app was killed (a crash, running out of memory)
    // rather than failing with an error. It stops automatic retries from
    // crashing the app over and over on the same call.
    private fun attempts(context: Context, r: Recording) = File(dir(context), r.fileName + ".attempts")

    /** Records the start of a run; returns how many earlier runs were cut short. */
    fun startAttempt(context: Context, r: Recording): Int {
        val f = attempts(context, r)
        val n = f.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 0
        f.writeText((n + 1).toString())
        return n
    }

    fun endAttempt(context: Context, r: Recording) = attempts(context, r).delete()
    fun loadError(context: Context, r: Recording): String? = error(context, r).takeIf { it.exists() }?.readText()
}
