package io.github.tpinchasi.calltranscripts

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

data class ModelInfo(val file: String, val label: String, val sizeMb: Int, val url: String?, val note: String)

/** A model to load: a file in Models.dir, or one bundled in the APK's assets. */
data class ModelRef(val name: String, val path: String, val bundled: Boolean)

/** Whisper models live in the app's external files dir
 *  (/sdcard/Android/data/<app>/files/models/), so they can be downloaded
 *  in the app or copied over USB with `adb push`. */
object Models {
    private const val HF = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main"

    val catalog = listOf(
        ModelInfo(
            "ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin", "ivrit.ai large-v3-turbo — Hebrew", 810, null,
            "Best for Hebrew.",
        ),
        ModelInfo("ggml-large-v3-turbo-q5_0.bin", "large-v3-turbo", 574, "$HF/ggml-large-v3-turbo-q5_0.bin", "Multilingual, accurate"),
        ModelInfo("ggml-medium-q5_0.bin", "medium", 539, "$HF/ggml-medium-q5_0.bin", "Multilingual, slower than turbo"),
        ModelInfo("ggml-small-q5_1.bin", "small", 190, "$HF/ggml-small-q5_1.bin", "Fast, rough Hebrew"),
        ModelInfo("ggml-base-q5_1.bin", "base", 60, "$HF/ggml-base-q5_1.bin", "Fastest, poor Hebrew — for testing"),
    )

    /** On-device summary model (llama.cpp GGUF): Google's official
     *  quantization-aware-trained Q4_0 build. The smallest model tested that
     *  writes real Hebrew call summaries (E2B only retold the call). */
    val summaryModel = ModelInfo(
        "gemma-4-E4B_q4_0-it.gguf", "Gemma 4 E4B — summaries", 4916,
        "https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/main/gemma-4-E4B_q4_0-it.gguf",
        "Writes a summary of each call, on the phone",
    )

    fun summaryModelFile(context: Context): File? =
        File(dir(context), summaryModel.file).takeIf { it.exists() }

    /** Gemma's vision part (from the same official repository), for
     *  reading pictures and documents in WhatsApp chats (ImageReader). */
    val visionModel = ModelInfo(
        "gemma-4-E4B-it-mmproj.gguf", "Gemma 4 E4B — pictures", 946,
        "https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/main/gemma-4-E4B-it-mmproj.gguf",
        "Reads pictures and documents (invitations, notices) in WhatsApp chats",
    )

    fun visionModelFile(context: Context): File? =
        File(dir(context), visionModel.file).takeIf { it.exists() }

    fun dir(context: Context): File = context.getExternalFilesDir("models")!!.apply { mkdirs() }

    /** Models built into this APK (see bundleModel in app/build.gradle.kts). */
    fun bundled(context: Context): List<String> =
        context.assets.list("models")?.filter { it.endsWith(".bin") }?.sorted() ?: emptyList()

    /** The selected model, or else the built-in one, or else any installed one. */
    fun active(context: Context, settings: Settings): ModelRef? {
        fun file(name: String) = File(dir(context), name).takeIf { it.exists() }?.let { ModelRef(name, it.path, false) }
        fun asset(name: String) = name.takeIf { it in bundled(context) }?.let { ModelRef(it, "models/$it", true) }
        return settings.model?.let { file(it) ?: asset(it) }
            ?: bundled(context).firstOrNull()?.let(::asset)
            ?: installed(context).firstOrNull()?.let { file(it.name) }
    }

    fun installed(context: Context): List<File> =
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".bin") }?.sortedBy { it.name } ?: emptyList()

    /** Downloads go to NAME.part and are renamed when complete, so a
     *  half-downloaded model is never picked up. */
    fun download(context: Context, model: ModelInfo) {
        val dm = context.getSystemService(DownloadManager::class.java)
        val request = DownloadManager.Request(Uri.parse(model.url))
            .setTitle("Whisper model: ${model.label}")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(context, "models", model.file + ".part")
        val id = dm.enqueue(request)
        prefs(context).edit().putLong(model.file, id).apply()
    }

    /** Fraction downloaded (0..1) for in-progress downloads, by file name.
     *  Also finishes completed downloads (renames .part) and forgets failed ones. */
    fun pollDownloads(context: Context): Map<String, Float> {
        val dm = context.getSystemService(DownloadManager::class.java)
        val p = prefs(context)
        val out = mutableMapOf<String, Float>()
        for ((file, idAny) in p.all) {
            val id = idAny as? Long ?: continue
            dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (!c.moveToFirst()) {
                    p.edit().remove(file).apply()
                    return@use
                }
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        File(dir(context), "$file.part").renameTo(File(dir(context), file))
                        p.edit().remove(file).apply()
                    }
                    DownloadManager.STATUS_FAILED -> {
                        File(dir(context), "$file.part").delete()
                        p.edit().remove(file).apply()
                    }
                    else -> out[file] = if (total > 0) done.toFloat() / total else 0f
                }
            }
        }
        return out
    }

    /** Copies a model file the user picked (e.g. from Downloads) into the
     *  models dir, via NAME.part so a half-copied file is never used.
     *  Returns the file name. */
    fun import(context: Context, uri: Uri): String {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?.substringAfterLast('/')
            ?: "imported-model.bin"
        require(name.endsWith(".bin")) { "Not a whisper model: pick a ggml-….bin file" }
        val part = File(dir(context), "$name.part")
        context.contentResolver.openInputStream(uri)!!.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 20) } }
        part.renameTo(File(dir(context), name))
        return name
    }

    private fun prefs(context: Context) = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
}
