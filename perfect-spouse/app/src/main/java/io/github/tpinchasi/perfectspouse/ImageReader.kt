package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import io.github.tpinchasi.calltranscripts.llama.EngineFailure
import io.github.tpinchasi.calltranscripts.llama.LlamaLib
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Reads a picture or a PDF with Gemma's vision part (Models.visionModel,
 * on top of the summary model, SummaryModel): the text in it, word for
 * word — or, if it has none, what it shows. The text then goes into the
 * chat's summary like a message, so dates in it become reminders and
 * events (an invitation's wedding and its "RSVP by").
 *
 * Copying the text worked better than asking for a description: tried on a
 * Hebrew wedding invitation with llama.cpp, the copy had every date, time,
 * place and phone number right (and a few words wrong); the description
 * got the weekday and the street wrong.
 *
 * Hebrew and Latin letters only (LlamaLib.nativeSetHebrewOnly): with the
 * 8-bit vision part, Gemma put Arabic letters in Hebrew words it copied.
 * Text in other scripts can't be copied as written.
 */
class ImageReader(
    private val context: Context,
    private val modelFile: File,
    private val visionFile: File,
    /** At most (Device.summaryThreads); fewer while the work is gentle (Device.limit). */
    private val threads: Int,
) {
    companion object {
        private const val TAG = "ImageReader"
        private const val CONTEXT_TOKENS = 4096
        private const val MAX_OUTPUT_TOKENS = 700
        /** Longest side: enough for an invitation's text; a 12MP photo is
         *  scaled down (the vision part scales to its own size anyway). */
        private const val MAX_SIDE = 1600
        private const val MAX_PDF_PAGES = 3
        private const val SYSTEM = "אתה קורא תמונות ומסמכים ומעתיק את הטקסט שבהם במדויק."
        private const val PROMPT = "העתק את כל הטקסט שבתמונה, מילה במילה, בשורות כמו בתמונה. " +
            "אם אין בה טקסט, תאר במשפט אחד מה רואים בה. אל תוסיף הסברים."
    }

    @Volatile private var handle = 0L
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        handle.takeIf { it != 0L }?.let { LlamaLib.nativeCancel(it) }
    }

    /** The text of each file, in order, or why it couldn't be read. Loads
     *  the vision part once for all of them. */
    fun read(files: List<File>, progress: (stage: String, fraction: Float) -> Unit): List<Result<String>> {
        if (!SummaryModel.loaded) progress("מתכוננים…", 0f)
        val (h, _) = SummaryModel.acquire(context, modelFile)
        handle = h
        LlamaLib.nativeSetHebrewOnly(h, true)
        try {
            progress("מתכוננים לקרוא תמונות…", 0f)
            require(LlamaLib.nativeLoadVision(h, visionFile.path, Device.limit(threads, SummaryModel.allOnNpu))) { "Couldn't load ${visionFile.name} — is the file complete?" }
            val marker = LlamaLib.nativeMediaMarker()
            return files.mapIndexed { i, f ->
                if (cancelled) throw CancellationException("cancelled")
                val t = SystemClock.elapsedRealtime()
                runCatching {
                    val pages = if (f.name.endsWith(".pdf", ignoreCase = true)) pdfPages(f) else listOf(decode(f))
                    pages.mapIndexed { p, bitmap ->
                        val stage = "קוראים תמונות ומסמכים (${i + 1} מתוך ${files.size})…"
                        ask(marker, bitmap) { fraction -> progress(stage, (i + (p + fraction) / pages.size) / files.size) }
                            .also { bitmap.recycle() }
                    }.joinToString("\n\n").trim()
                }.onSuccess {
                    Log.i(TAG, "${f.name}: ${SystemClock.elapsedRealtime() - t}ms")
                }.onFailure {
                    if (it is CancellationException) throw it
                    Log.e(TAG, "couldn't read ${f.name}", it)
                }
            }
        } finally {
            // The vision part is ~1GB: don't keep it with the model.
            LlamaLib.nativeFreeVision(handle)
            handle = 0L
            SummaryModel.release(context)
        }
    }

    /** A picture's text. Where the NPU can't take it (EngineFailure), the model and its vision part
     *  are loaded afresh and it's read again, as Summarizer's steps are: not marked unreadable. */
    private fun ask(marker: String, bitmap: Bitmap, progress: (Float) -> Unit): String {
        var tries = 0
        while (true) {
            val npu = SummaryModel.onNpu
            try {
                return ask(handle, marker, bitmap, progress).also {
                    if (tries > 0) {
                        Npu.recovered(context, Npu.Engine.GEMMA, tries, if (npu) "on the NPU" else "on the CPU")
                        if (!npu) SummaryModel.freeWhenIdle()
                    }
                }
            } catch (e: EngineFailure) {
                if (!npu || cancelled) throw e
                tries++
                Npu.stepFailed(context, Npu.Engine.GEMMA, e.message, tries)
                handle = SummaryModel.reload(context, modelFile) ?: throw e
                LlamaLib.nativeSetHebrewOnly(handle, true)
                require(LlamaLib.nativeLoadVision(handle, visionFile.path, Device.limit(threads, SummaryModel.allOnNpu))) { "Couldn't load ${visionFile.name}" }
            }
        }
    }

    private fun ask(h: Long, marker: String, bitmap: Bitmap, progress: (Float) -> Unit): String {
        val w = bitmap.width
        val hgt = bitmap.height
        val pixels = IntArray(w * hgt).also { bitmap.getPixels(it, 0, w, 0, 0, w, hgt) }
        val rgb = ByteArray(w * hgt * 3)
        for (i in pixels.indices) {
            val c = pixels[i]
            rgb[3 * i] = Color.red(c).toByte()
            rgb[3 * i + 1] = Color.green(c).toByte()
            rgb[3 * i + 2] = Color.blue(c).toByte()
        }
        val out = Npu.computing(context, Npu.Engine.GEMMA, SummaryModel.onNpu) {
            LlamaLib.nativeChatImage(
                h, SYSTEM.toByteArray(), "$marker\n$PROMPT".toByteArray(), w, hgt, rgb,
                MAX_OUTPUT_TOKENS, CONTEXT_TOKENS, Device.limit(threads, SummaryModel.allOnNpu), 0.2f,
            ) { phase, done, total ->
                progress(if (phase == 0) 0.6f * done / total.coerceAtLeast(1) else 0.6f + 0.4f * done / total.coerceAtLeast(1))
            }
        } ?: throw CancellationException("cancelled")
        return String(out, Charsets.UTF_8).trim()
    }

    /** A picture, scaled down to at most MAX_SIDE. */
    private fun decode(f: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        require(bounds.outWidth > 0) { "Not a picture Android can open" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("Not a picture Android can open")
        return fit(b)
    }

    private fun fit(b: Bitmap): Bitmap {
        val side = maxOf(b.width, b.height)
        if (side <= MAX_SIDE) return b
        val scale = MAX_SIDE.toFloat() / side
        return Bitmap.createScaledBitmap(b, (b.width * scale).toInt(), (b.height * scale).toInt(), true).also { if (it != b) b.recycle() }
    }

    /** A PDF's first pages, as pictures on white. */
    private fun pdfPages(f: File): List<Bitmap> =
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                (0 until minOf(pdf.pageCount, MAX_PDF_PAGES)).map { i ->
                    pdf.openPage(i).use { page ->
                        val scale = MAX_SIDE.toFloat() / maxOf(page.width, page.height)
                        val b = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        b.eraseColor(Color.WHITE)
                        page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    }
                }
            }
        }
}
