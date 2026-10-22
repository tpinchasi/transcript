package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Transcripts are stored as <recording file name>.json in app storage
 *  (keyed by file name, which survives media rescans; MediaStore ids don't).
 *  A failed run leaves <name>.error so auto-transcribe doesn't retry it forever;
 *  a failed summary, <name>.summary-error. A transcript outlives its recording:
 *  the user may clear out the Phone app's recordings, and keep the summaries. */
object Store {
    private fun dir(context: Context) = File(context.filesDir, "transcripts").apply { mkdirs() }
    private fun json(context: Context, name: String) = File(dir(context), "$name.json")
    private fun json(context: Context, r: Recording) = json(context, r.fileName)
    private fun error(context: Context, r: Recording) = File(dir(context), r.fileName + ".error")
    private fun summaryError(context: Context, name: String) = File(dir(context), "$name.summary-error")

    fun has(context: Context, r: Recording) = json(context, r).let { it.exists() && it.length() > 0 }

    /** The recordings' file names that have a transcript. */
    fun names(context: Context): List<String> =
        dir(context).list()?.filter { it.endsWith(".json") }?.map { it.removeSuffix(".json") } ?: emptyList()

    /** When a transcript was saved (for a recording that's gone: its time). */
    fun savedAt(context: Context, name: String): Long = json(context, name).lastModified()

    fun load(context: Context, r: Recording): Transcript? = load(context, r.fileName)

    /** Null if there's no transcript — or an unreadable one (e.g. cut short by
     *  a crash), which is then treated as not transcribed rather than crashing. */
    fun load(context: Context, name: String): Transcript? = parsed.get(json(context, name))

    /** Parsed once while unchanged (ParsedFiles): אירועים reads every call's. */
    private val parsed = ParsedFiles { f ->
        if (!f.exists()) null
        else try {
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
        parsed.forget(json(context, r))
        error(context, r).delete()
        attempts(context, r).delete()
        if (t.summary != null) summaryError(context, r.fileName).delete()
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

    /** A call kept a week (People.pruneHistory): its transcript goes, and a
     *  mark stays, so its recording (still in the Phone app) isn't taken for
     *  one not transcribed yet, and transcribed again. */
    fun forget(context: Context, name: String) {
        delete(context, name)
        File(dir(context), "$name.forgotten").createNewFile()
    }

    fun forgotten(context: Context, r: Recording): Boolean = File(dir(context), r.fileName + ".forgotten").exists()

    fun delete(context: Context, name: String) {
        listOf(".json", ".error", ".attempts", ".summary-error").forEach { File(dir(context), name + it).delete() }
    }

    /** The summary couldn't be written (the transcript is fine). */
    fun saveSummaryError(context: Context, r: Recording, message: String) = summaryError(context, r.fileName).writeText(message)
    fun summaryFailed(context: Context, name: String): Boolean = summaryError(context, name).exists()
    fun loadError(context: Context, r: Recording): String? = error(context, r).takeIf { it.exists() }?.readText()
}
