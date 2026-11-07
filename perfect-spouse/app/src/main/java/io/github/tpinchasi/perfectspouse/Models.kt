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
 * The models, none of them the user's concern, downloaded on first start,
 * all at once (5.6GB), with Android's DownloadManager, which carries on
 * with the app closed and resumes after a lost connection; over Wi-Fi only,
 * unless the user agrees to mobile data:
 *  - speech to text: ivrit.ai's Hebrew whisper, as deploy.sh mixes it (an
 *    8-bit encoder and a 5-bit decoder, which only our whisper.cpp patch
 *    reads), from the app's own Hugging Face repo. Until 22.10.2026 it was
 *    in the Google Play bundle (an install-time asset pack): 810MB more in
 *    every download from Play. The full flavor (deploy.sh) still has it
 *    built in;
 *  - summaries: Gemma 4 E4B, and its vision part for pictures.
 *
 * Downloads go to NAME.part and are renamed once complete and the right
 * size, so a half-downloaded model is never used. They're in the app's
 * external files dir (/sdcard/Android/data/<app>/files/models/), so
 * deploy.sh can copy them over USB instead.
 *
 * A model that was replaced (`replaced`) is still used until its
 * replacement is in, which is downloaded quietly; then it's deleted.
 */
object Models {
    /** The Hebrew model (see bundleModel in app/build.gradle.kts). */
    private const val SPEECH = "ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin"
    /** Pinned: the revision uploaded (its SHA-256: 15fc8264…0e68, as deploy.sh makes it). */
    private const val IVRIT = "https://huggingface.co/tpinchasi/ivrit-whisper-large-v3-turbo-ggml-q8enc-q5dec/resolve/9152e5d3e5c99616b70e4b19403e90e23edb9338"
    private const val GEMMA = "https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/main"
    /** Pinned: the revisions tested (the files' SHA-256: df0fd4ee…a4de3, 197f49a9…6edd1). */
    private const val UNSLOTH = "https://huggingface.co/unsloth/gemma-4-E4B-it-qat-GGUF/resolve/8c5a9e4fd5482e2be20fe0bf013b4c262a8f4265"
    private const val GGML = "https://huggingface.co/ggml-org/gemma-4-E4B-it-GGUF/resolve/b8093469224f83f5c38f691eb906c380e9e63114"
    /** Pinned: the list's last commit (the file's SHA-256: a69a3f39…f773). */
    private const val FREQUENCY_WORDS = "https://raw.githubusercontent.com/hermitdave/FrequencyWords/525f9b560de45753a5ea01069454e72e9aa541c6/content/2018/he"

    /** Unsloth's build of Google's quantization-aware E4B: the same weights
     *  as Google's Q4_0, packed in 4.2GB instead of 5.15GB. On the phone's
     *  own chats and calls (15.10.2026) it summarized as well, at the same
     *  speed; smaller models didn't (see Summarizer). */
    val summaryModel = ModelInfo("gemma-4-E4B-it-qat-UD-Q4_K_XL.gguf", 4_215_695_776, "$UNSLOTH/gemma-4-E4B-it-qat-UD-Q4_K_XL.gguf")

    /** Gemma's vision part, for pictures and documents in chats (ImageReader):
     *  llama.cpp's 8-bit build, 560MB instead of 0.99GB. On the phone's own
     *  pictures it read as well, with letters of other scripts ruled out
     *  (it put Arabic in Hebrew words otherwise). */
    val visionModel = ModelInfo("mmproj-gemma-4-E4B-it-Q8_0.gguf", 559_874_816, "$GGML/mmproj-gemma-4-E4B-it-Q8_0.gguf")

    /** The Hebrew speech model, unless it's built in (the full flavor). */
    val speechModel = ModelInfo(SPEECH, 809_970_795, "$IVRIT/$SPEECH")

    /** Hebrew words and how often each was said in films' subtitles (Words,
     *  for Misheard): FrequencyWords, Hermit Dave, CC BY-SA 4.0. Not a model,
     *  but downloaded with them; the app works without it meanwhile. */
    val wordList = ModelInfo("he_full.txt", 19_215_890, "$FREQUENCY_WORDS/he_full.txt")

    /** The speech model first: it's the smallest, and calls wait for it. */
    private val all = listOf(speechModel, summaryModel, visionModel, wordList)

    /** What to download: all of them, but the speech model when it's built in
     *  (the full flavor, deploy.sh). An install of a version that had it in
     *  its bundle loses it with the update and downloads it, once. */
    private fun downloads(context: Context): List<ModelInfo> =
        (if (builtIn(context)) all - speechModel else all) + if (Settings.load(context).listen) Listen.files else emptyList()

    private fun builtIn(context: Context) = context.assets.list("models")?.any { it.endsWith(".bin") } == true

    /** What each model replaced: Google's own files, until 15.10.2026. */
    private val replaced = mapOf(
        summaryModel to listOf(ModelInfo("gemma-4-E4B_q4_0-it.gguf", 5_154_941_280, "$GEMMA/gemma-4-E4B_q4_0-it.gguf")),
        visionModel to listOf(ModelInfo("gemma-4-E4B-it-mmproj.gguf", 991_552_256, "$GEMMA/gemma-4-E4B-it-mmproj.gguf")),
    )

    /** Space to keep free beyond the downloads. */
    private const val SPARE_BYTES = 500L shl 20

    fun dir(context: Context): File = context.getExternalFilesDir("models")!!.apply { mkdirs() }

    private fun ready(dir: File, m: ModelInfo): File? = File(dir, m.file).takeIf { it.length() == m.bytes }
    private fun ready(context: Context, m: ModelInfo): File? = ready(dir(context), m)

    /** The summary model and the vision part, or until they're downloaded, the ones they replaced. */
    fun summaryModelFile(context: Context): File? = inUse(dir(context), summaryModel)
    fun visionModelFile(context: Context): File? = inUse(dir(context), visionModel)
    fun wordListFile(context: Context): File? = ready(context, wordList)

    internal fun inUse(dir: File, m: ModelInfo): File? = ready(dir, m) ?: replaced[m].orEmpty().firstNotNullOfOrNull { ready(dir, it) }

    /** Whether `m` is still to replace a model that's in use. */
    private fun replaces(dir: File, m: ModelInfo) = ready(dir, m) == null && replaced[m].orEmpty().any { ready(dir, it) != null }

    /** A replaced model is in use: its replacement is to be downloaded, even
     *  if no download was ever started (the models came over USB). */
    fun replacing(context: Context) = replacingIn(dir(context))

    internal fun replacingIn(dir: File) = all.any { replaces(dir, it) }

    /** Deletes replaced models once their replacement is in. One still
     *  loaded (SummaryModel) keeps working: the file goes when it's freed. */
    internal fun dropReplaced(dir: File) {
        for ((m, old) in replaced) {
            if (ready(dir, m) == null) continue
            for (o in old) File(dir, o.file).takeIf { it.exists() }?.delete()
        }
    }

    /** The speech model: the built-in one, else the one downloaded (or copied to the phone); null until then. */
    fun speech(context: Context): ModelRef? {
        context.assets.list("models")?.firstOrNull { it.endsWith(".bin") }?.let { return ModelRef(it, "models/$it", true) }
        return (ready(context, speechModel) ?: dir(context).listFiles { f -> f.name.endsWith(".bin") && f.name != SPEECH }?.firstOrNull())
            ?.let { ModelRef(it.name, it.path, false) }
    }

    /** Whisper, with its encoder on the Snapdragon NPU where it can be (Npu); otherwise on the CPU. */
    fun openWhisper(context: Context, model: ModelRef): Long = load(context, model).also { opened[it] = model }

    /** The speech models open, by handle, to open again ([reopenWhisper]). */
    private val opened = java.util.concurrent.ConcurrentHashMap<Long, ModelRef>()

    /** Handles opened again ([reopenWhisper]): the handle given out → the one open now. */
    private val reopened = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /** The open handle for `handle` (as given out by [openWhisper]). */
    fun currentWhisper(handle: Long): Long = reopened[handle] ?: handle

    /**
     * A step failed on `handle`'s model (EngineFailure: the NPU couldn't
     * take it, as Gemma's, Summarizer.step): freed and opened again — on the
     * NPU, or the CPU if Npu.stepFailed said so — under the same handle
     * ([currentWhisper]).
     */
    fun reopenWhisper(context: Context, handle: Long) {
        val model = opened[handle] ?: error("not an open speech model")
        val old = currentWhisper(handle)
        onNpu -= old
        WhisperLib.nativeFree(old)
        val h = load(context, model)
        require(h != 0L) { "Couldn't load ${model.name}" }
        reopened[handle] = h
    }

    private fun load(context: Context, model: ModelRef): Long {
        val dir = context.applicationInfo.nativeLibraryDir
        WhisperLib.init(dir)
        if (Npu.forLoad(context, Npu.Engine.WHISPER)) {
            val there = Npu.guarded(context, Npu.Engine.WHISPER) { WhisperLib.nativeLoadNpu(dir) }
            Npu.found(context, Npu.Engine.WHISPER, there)
            if (there) {
                val h = Npu.guarded(context, Npu.Engine.WHISPER) { open(context, model, true) }
                if (h != 0L) return h.also { onNpu += it; Trail.note(context, "speech model loaded, the encoder on the NPU") }
                Npu.failed(context, Npu.Engine.WHISPER, "loading on the NPU failed")
            }
        }
        return open(context, model, false)
    }

    /** The speech models open with their encoder on the NPU (Npu.computing). */
    private val onNpu: MutableSet<Long> = java.util.Collections.synchronizedSet(mutableSetOf())

    fun whisperOnNpu(handle: Long) = handle in onNpu

    fun freeWhisper(handle: Long) {
        val h = currentWhisper(handle)
        reopened -= handle
        opened -= handle
        onNpu -= h
        WhisperLib.nativeFree(h)
    }

    private fun open(context: Context, model: ModelRef, npu: Boolean): Long =
        if (model.bundled) WhisperLib.nativeInitFromAsset(context.assets, model.path, npu) else WhisperLib.nativeInit(model.path, npu)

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

    /** Downloads are to go on: started at setup, a replaced model in use (the
     *  models came over USB), or the speech model missing once set up — an
     *  install of a version that had it in its bundle, updated (0.9.15). */
    fun wanted(context: Context) = started(context) || replacing(context) || (speech(context) == null && Settings.load(context).onboarded)

    /** Whether every file is downloaded or downloading. */
    fun tracked(context: Context) = downloads(context).all { ready(context, it) != null || prefs(context).contains(it.file) }

    private const val STARTED = "@started"

    /** Starts downloading whatever's missing and isn't downloading already
     *  (also after a failure: it's simply tried again). A replacement is
     *  over Wi-Fi only: the model it replaces works meanwhile. */
    fun ensureDownloads(context: Context, onMobileData: Boolean = Settings.load(context).downloadOnMobileData) {
        finishDownloads(context)
        val p = prefs(context)
        p.edit().putBoolean(STARTED, true).apply()
        val todo = downloads(context).filter { ready(context, it) == null && !p.contains(it.file) }
        if (todo.isEmpty() || missingSpace(context) > 0) return
        val dm = context.getSystemService(DownloadManager::class.java)
        for (m in todo) {
            File(dir(context), m.file + ".part").delete()
            val request = DownloadManager.Request(Uri.parse(m.url))
                .setTitle(context.getString(R.string.app_name))
                .setDescription(context.getString(R.string.download_description))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setAllowedOverMetered(onMobileData && !replaces(dir(context), m))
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
        for (m in downloads(context)) {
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
        if (wanted(context) && !tracked(context)) ensureDownloads(context)
        val dm = context.getSystemService(DownloadManager::class.java)
        val p = prefs(context)
        var done = 0L
        var wifi = false
        var network = false
        for (m in downloads(context)) {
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
        val total = downloads(context).sumOf { it.bytes }
        // Ready to work: a replaced model will do while its replacement downloads.
        val ready = speech(context) != null && summaryModelFile(context) != null && visionModelFile(context) != null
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
        val need = downloads(context).filter { ready(context, it) == null && !p.contains(it.file) }.sumOf { it.bytes }
        if (need == 0L) return 0
        val free = StatFs(dir(context).path).availableBytes
        return (need + SPARE_BYTES - free).coerceAtLeast(0)
    }

    /** Renames completed downloads into place (if complete), forgets failed
     *  ones so that ensureDownloads tries them again, and deletes the models
     *  they replace once in. */
    @Synchronized
    fun finishDownloads(context: Context) {
        val dm = context.getSystemService(DownloadManager::class.java)
        val p = prefs(context)
        for (m in downloads(context)) {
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
        dropReplaced(dir(context))
    }

    private fun prefs(context: Context) = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
}

/** A download finished (even with the app closed): put it in place; with
 *  the speech model in, transcribe the calls that waited for it; once the
 *  summary models are, summarize what waited for them. */
class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Models.finishDownloads(context)
        Jobs.changes.value++
        val speech = Models.speech(context) != null
        val summaries = Models.summaryModelFile(context) != null && Models.visionModelFile(context) != null
        if (!speech && !summaries) return
        val pending = goAsync()
        Thread {
            try {
                if (speech) runCatching { NewRecordingJob.enqueuePending(context) }
                if (speech && summaries) {
                    val waiting = Backlog.summarizeWaiting(context)
                    if (Settings.load(context).onboarded) Backlog.announceReady(context, waiting)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
