package io.github.tpinchasi.perfectspouse

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import io.github.tpinchasi.calltranscripts.WhisperLib
import java.io.File

/** A model the app downloads by itself on first start. */
data class ModelInfo(val file: String, val bytes: Long, val url: String)

/** The speech model to load: built into the APK's assets, or a file. */
data class ModelRef(val name: String, val path: String, val bundled: Boolean)

/**
 * The models, none of them the user's concern:
 *  - speech to text: ivrit.ai's Hebrew whisper, built into the APK
 *    (deploy.sh makes it; only the 1.6GB full model is published);
 *  - summaries: Gemma 4 E4B, and its vision part for pictures — downloaded
 *    on first start, both at once (6.1GB), with Android's DownloadManager,
 *    which carries on with the app closed and resumes after a lost
 *    connection. Over Wi-Fi only, unless the user agrees to mobile data.
 *
 * Downloads go to NAME.part and are renamed once complete and the right
 * size, so a half-downloaded model is never used. They're in the app's
 * external files dir (/sdcard/Android/data/<app>/files/models/), so
 * deploy.sh can copy them over USB instead.
 */
object Models {
    /** The built-in Hebrew model (see bundleModel in app/build.gradle.kts). */
    private const val SPEECH = "ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin"
    private const val GEMMA = "https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/main"

    /** Google's official quantization-aware Q4_0 build: the smallest model
     *  tested that writes real Hebrew summaries (see Summarizer). */
    val summaryModel = ModelInfo("gemma-4-E4B_q4_0-it.gguf", 5_154_941_280, "$GEMMA/gemma-4-E4B_q4_0-it.gguf")

    /** Gemma's vision part, for pictures and documents in chats (ImageReader). */
    val visionModel = ModelInfo("gemma-4-E4B-it-mmproj.gguf", 991_552_256, "$GEMMA/gemma-4-E4B-it-mmproj.gguf")

    private val downloads = listOf(summaryModel, visionModel)

    /** Space to keep free beyond the downloads. */
    private const val SPARE_BYTES = 500L shl 20

    fun dir(context: Context): File = context.getExternalFilesDir("models")!!.apply { mkdirs() }

    private fun ready(context: Context, m: ModelInfo): File? = File(dir(context), m.file).takeIf { it.length() == m.bytes }

    fun summaryModelFile(context: Context): File? = ready(context, summaryModel)
    fun visionModelFile(context: Context): File? = ready(context, visionModel)

    /** The speech model: the built-in one, else one copied to the phone. */
    fun speech(context: Context): ModelRef? {
        context.assets.list("models")?.firstOrNull { it.endsWith(".bin") }?.let { return ModelRef(it, "models/$it", true) }
        return (File(dir(context), SPEECH).takeIf { it.exists() } ?: dir(context).listFiles { f -> f.name.endsWith(".bin") }?.firstOrNull())
            ?.let { ModelRef(it.name, it.path, false) }
    }

    fun openWhisper(context: Context, model: ModelRef): Long {
        WhisperLib.init(context.applicationInfo.nativeLibraryDir)
        return if (model.bundled) WhisperLib.nativeInitFromAsset(context.assets, model.path) else WhisperLib.nativeInit(model.path)
    }

    /** Where the downloads stand, for the screens. */
    data class Status(
        val ready: Boolean,
        /** 0..1, over both files. */
        val fraction: Float,
        val doneBytes: Long,
        val totalBytes: Long,
        /** Waiting for Wi-Fi (mobile data not allowed), or for any connection. */
        val waitingForWifi: Boolean = false,
        val waitingForNetwork: Boolean = false,
        /** Not enough free space to download; how much more is needed. */
        val missingBytes: Long = 0,
    )

    /** Whether the downloads were started (first-run setup): from then on a
     *  failed one is simply started again (status()). */
    fun started(context: Context) = prefs(context).getBoolean(STARTED, false)

    /** Whether every file is downloaded or downloading. */
    fun tracked(context: Context) = downloads.all { ready(context, it) != null || prefs(context).contains(it.file) }

    private const val STARTED = "@started"

    /** Starts downloading whatever's missing and isn't downloading already
     *  (also after a failure: it's simply tried again). */
    fun ensureDownloads(context: Context, onMobileData: Boolean = Settings.load(context).downloadOnMobileData) {
        finishDownloads(context)
        val p = prefs(context)
        p.edit().putBoolean(STARTED, true).apply()
        val todo = downloads.filter { ready(context, it) == null && !p.contains(it.file) }
        if (todo.isEmpty() || missingSpace(context) > 0) return
        val dm = context.getSystemService(DownloadManager::class.java)
        for (m in todo) {
            File(dir(context), m.file + ".part").delete()
            val request = DownloadManager.Request(Uri.parse(m.url))
                .setTitle(context.getString(R.string.app_name))
                .setDescription(context.getString(R.string.download_description))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setAllowedOverMetered(onMobileData)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(context, "models", m.file + ".part")
            p.edit().putLong(m.file, dm.enqueue(request)).apply()
        }
    }

    /** The user agreed to mobile data: restart the downloads waiting for Wi-Fi without it. */
    fun allowMobileData(context: Context) {
        Settings.update(context) { it.copy(downloadOnMobileData = true) }
        val dm = context.getSystemService(DownloadManager::class.java)
        val p = prefs(context)
        for (m in downloads) {
            val id = p.getLong(m.file, -1).takeIf { it >= 0 } ?: continue
            val waiting = dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_PAUSED &&
                    c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)) == DownloadManager.PAUSED_QUEUED_FOR_WIFI
            } ?: false
            if (waiting) {
                dm.remove(id)
                p.edit().remove(m.file).apply()
            }
        }
        ensureDownloads(context, onMobileData = true)
    }

    /** How the downloads are doing; also finishes completed ones, and starts
     *  again any that failed (or couldn't start for lack of space, now freed). */
    fun status(context: Context): Status {
        finishDownloads(context)
        if (started(context) && !tracked(context)) ensureDownloads(context)
        val dm = context.getSystemService(DownloadManager::class.java)
        val p = prefs(context)
        var done = 0L
        var wifi = false
        var network = false
        for (m in downloads) {
            if (ready(context, m) != null) {
                done += m.bytes
                continue
            }
            val id = p.getLong(m.file, -1).takeIf { it >= 0 } ?: continue
            dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (!c.moveToFirst()) return@use
                done += c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)).coerceAtLeast(0)
                if (c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_PAUSED) {
                    when (c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))) {
                        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> wifi = true
                        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> network = true
                    }
                }
            }
        }
        val total = downloads.sumOf { it.bytes }
        val ready = downloads.all { ready(context, it) != null }
        // The network as it is now: DownloadManager may not have said yet.
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val online = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val metered = online && !caps!!.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val onMobile = Settings.load(context).downloadOnMobileData
        return Status(
            ready, (done.toDouble() / total).toFloat().coerceIn(0f, 1f), done, total,
            waitingForWifi = !ready && (wifi || (metered && !onMobile)),
            waitingForNetwork = !ready && (network || !online),
            missingBytes = if (ready) 0 else missingSpace(context),
        )
    }

    /** Free space still needed for the downloads not yet started (0: enough). */
    private fun missingSpace(context: Context): Long {
        val p = prefs(context)
        val need = downloads.filter { ready(context, it) == null && !p.contains(it.file) }.sumOf { it.bytes }
        if (need == 0L) return 0
        val free = StatFs(dir(context).path).availableBytes
        return (need + SPARE_BYTES - free).coerceAtLeast(0)
    }

    /** Renames completed downloads into place (if complete), and forgets
     *  failed ones so that ensureDownloads tries them again. */
    @Synchronized
    fun finishDownloads(context: Context) {
        val dm = context.getSystemService(DownloadManager::class.java)
        val p = prefs(context)
        for (m in downloads) {
            val id = p.getLong(m.file, -1).takeIf { it >= 0 } ?: continue
            val status = dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (c.moveToFirst()) c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else null
            }
            val part = File(dir(context), m.file + ".part")
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    if (part.length() == m.bytes) part.renameTo(File(dir(context), m.file)) else part.delete()
                    p.edit().remove(m.file).apply()
                }
                DownloadManager.STATUS_FAILED, null -> {
                    part.delete()
                    p.edit().remove(m.file).apply()
                }
            }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
}

/** A download finished (even with the app closed): put it in place, and
 *  once both are, summarize what waited for them. */
class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Models.finishDownloads(context)
        Jobs.changes.value++
        if (Models.summaryModelFile(context) != null && Models.visionModelFile(context) != null) {
            val pending = goAsync()
            Thread {
                try {
                    val waiting = Backlog.summarizeWaiting(context)
                    if (Settings.load(context).onboarded) Backlog.announceReady(context, waiting)
                } finally {
                    pending.finish()
                }
            }.start()
        }
    }
}
