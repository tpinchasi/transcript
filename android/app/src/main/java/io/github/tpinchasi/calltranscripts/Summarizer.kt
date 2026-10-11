package io.github.tpinchasi.calltranscripts

import android.os.SystemClock
import io.github.tpinchasi.calltranscripts.llama.LlamaLib
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CancellationException

/**
 * Summarizes a transcript on the phone with a small language model (Gemma 4
 * E4B via llama.cpp).
 *
 * Model and prompt came out of a bake-off on a real Hebrew call: the 2B
 * models (Gemma E2B, DictaLM 1.7B) either retold the call turn by turn or
 * got facts wrong when asked to summarize; Gemma E4B with the summary-style
 * prompt below wrote a real, mostly accurate summary. The prompt gives the
 * call details the app knows and puts the instructions after the
 * transcript. Summarizing a normal call in small pieces one after another
 * was tested too, and was worse, so normal calls go in one pass.
 *
 * Long calls that don't fit the model's context are split into ~3,000-token
 * parts (about 7-8 minutes) at speaker turns; each part is summarized, and
 * the part summaries are combined into one, in rounds if needed.
 */
class Summarizer(private val modelFile: File, private val threads: Int) {
    companion object {
        const val CONTEXT_TOKENS = 8192
        private const val MAX_OUTPUT_TOKENS = 900
        /** Inputs up to this size go in one pass (leaves room for prompt + reply). */
        private const val SINGLE_PASS_TOKENS = 5500
        private const val PART_TOKENS = 3000
        private const val TEMPERATURE = 0.2f
        /** One speaker talking longer than this (in characters, ~500 tokens)
         *  goes on several lines, so a long call can always be split into
         *  parts — even if everything got the same speaker. */
        private const val MAX_LINE_CHARS = 2000

        // Summary style (prompt "A" in the bake-off): an overview plus at most
        // five topic-grouped points, in the model's own words. The earlier
        // "be concrete, only what was said" prompt made the model retell the
        // call turn by turn instead of summarizing it.
        private const val SYSTEM_HE = """אתה כותב סיכומים קצרים של שיחות טלפון, בעברית.
- סיכום הוא לא שחזור של השיחה: אל תעבור על השיחה משפט אחרי משפט, ואל תכתוב "דובר א אמר" או "דובר ב ציין". אל תצטט.
- כתוב במילים שלך מה קרה ומה הוחלט, כמו שהיית מספר לחבר על השיחה.
- קבץ לפי נושאים, לא לפי הסדר שבו דיברו. דלג על שיחת חולין ועל דברים לא מובנים.
- כתוב רק דברים שעולים מהשיחה. אם משהו לא ברור, השמט אותו.
- התמלול נוצר אוטומטית ויש בו מילים שגויות; סימון הדוברים עלול להיות שגוי."""

        private const val FORMAT_HE = """כתוב סיכום במבנה הזה, וקצר ככל האפשר:
**בקצרה:** 2 עד 4 משפטים — על מה השיחה ומה המצב.
**עיקרי הדברים:** עד 5 נקודות, אחת לכל נושא, כל אחת עד 15 מילים. כלול שמות, תאריכים ומספרים חשובים.
**להמשך:** מה צריך לעשות או מה תוכנן, ומתי. אם אין — "אין"."""

        // Long calls: each part becomes concrete notes (accurate, not yet a
        // summary); the notes are then compressed into the summary above.
        private const val PART_FORMAT_HE = """כתוב רשימה של הפרטים החשובים שעלו בחלק הזה של השיחה: 4 עד 10 נקודות קצרות, כל אחת עם פרט קונקרטי (שם, תאריך, חודש, מספר או חברה), וכן מה מישהו אמר שיעשה. כתוב רק מה שנאמר."""

        private const val SYSTEM_EN = """You write short summaries of phone calls.
- A summary is not a retelling: don't walk through the call line by line, and don't write "Speaker A said" or "Speaker B mentioned". Don't quote.
- Say in your own words what happened and what was decided, as if telling a friend about the call.
- Group by topic, not by the order things were said. Skip small talk and anything unclear.
- Only write what comes from the call. If something is unclear, leave it out.
- The transcript is automatic and has wrong words; speaker labels may be wrong."""

        private const val FORMAT_EN = """Write a summary in this structure, as short as possible:
**In short:** 2 to 4 sentences — what the call was about and where things stand.
**Main points:** up to 5 points, one per topic, each at most 15 words. Include important names, dates and numbers.
**Next steps:** what needs doing or was planned, and when. If none, "None"."""

        private const val PART_FORMAT_EN = """List the important details from this part of the call: 4 to 10 short points, each with a concrete detail (name, date, month, number or company), and what anyone said they'd do. Only what was said."""
    }

    data class Result(val text: String, val model: String, val ms: Long, val passes: Int)

    @Volatile private var handle = 0L
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        handle.takeIf { it != 0L }?.let { LlamaLib.nativeCancel(it) }
    }

    fun summarize(
        recording: Recording,
        transcript: Transcript,
        progress: (stage: String, fraction: Float) -> Unit,
    ): Result {
        val t0 = SystemClock.elapsedRealtime()
        val hebrew = transcript.language == "he" || transcript.segments.joinToString(" ") { it.text }
            .let { t -> t.count { it in '֐'..'׿' } > t.count { it in 'A'..'z' } }
        progress("Loading summary model…", 0f)
        val h = LlamaLib.nativeLoad(modelFile.path)
        require(h != 0L) { "Couldn't load ${modelFile.name} — is the file complete?" }
        handle = h
        try {
            val p = Prompts(hebrew, header(recording, transcript, hebrew))
            val lines = turns(transcript, hebrew)
            val all = lines.joinToString("\n")
            var passes = 0
            fun chat(user: String, stage: String, base: Float, span: Float): String {
                if (cancelled) throw CancellationException("cancelled")
                passes++
                val out = LlamaLib.nativeChat(
                    h, p.system.toByteArray(), user.toByteArray(), MAX_OUTPUT_TOKENS, CONTEXT_TOKENS, threads, TEMPERATURE,
                ) { phase, done, total ->
                    // Reading the prompt is most of the time on a phone; writing the rest.
                    val f = if (phase == 0) 0.7f * done / total.coerceAtLeast(1) else 0.7f + 0.3f * done / total.coerceAtLeast(1)
                    progress(stage, base + span * f)
                } ?: throw CancellationException("cancelled")
                return String(out, Charsets.UTF_8).trim()
            }

            val text = if (tokens(all) <= SINGLE_PASS_TOKENS) {
                chat(p.single(all), "Summarizing…", 0f, 1f)
            } else {
                // Map: summarize each ~PART_TOKENS part of the call.
                val parts = split(lines, PART_TOKENS)
                var notes = parts.mapIndexed { i, part ->
                    p.part(i + 1, parts.size, part.joinToString("\n")).let { user ->
                        p.labelPart(i + 1, chat(user, "Summarizing part ${i + 1} of ${parts.size}…", 0.8f * i / parts.size, 0.8f / parts.size))
                    }
                }
                // Reduce: merge part notes until they fit one final pass.
                while (tokens(notes.joinToString("\n\n")) > SINGLE_PASS_TOKENS && notes.size > 1) {
                    notes = split(notes, PART_TOKENS).map { group ->
                        chat(p.merge(group.joinToString("\n\n")), "Combining parts…", 0.8f, 0f)
                    }
                }
                chat(p.combine(notes.joinToString("\n\n")), "Combining parts…", 0.8f, 0.2f)
            }
            return Result(
                text,
                modelFile.name.removeSuffix(".gguf"),
                SystemClock.elapsedRealtime() - t0,
                passes,
            )
        } finally {
            handle = 0L
            LlamaLib.nativeFree(h)
        }
    }

    private fun tokens(text: String) = LlamaLib.nativeCountTokens(handle, text.toByteArray())

    /** Groups consecutive items into chunks of at most `budget` tokens. */
    private fun split(items: List<String>, budget: Int): List<List<String>> {
        val out = mutableListOf<MutableList<String>>()
        var used = 0
        for (item in items) {
            val n = tokens(item) + 1
            if (out.isEmpty() || (used + n > budget && out.last().isNotEmpty())) {
                out += mutableListOf<String>()
                used = 0
            }
            out.last() += item
            used += n
        }
        return out
    }

    /** One line per speaker turn (long ones split, see MAX_LINE_CHARS),
     *  labelled with the speaker's name if renamed, else "דובר א/ב/…"
     *  (Hebrew labels summarized better than "Speaker 1"). */
    private fun turns(t: Transcript, hebrew: Boolean): List<String> {
        if (t.speakers.isEmpty()) return t.segments.map { it.text }
        val letters = if (hebrew) "אבגדהוזחטי" else "ABCDEFGHIJ"
        fun label(i: Int): String {
            val name = t.speakers[i]
            return if (name != "Speaker ${i + 1}") name
            else (if (hebrew) "דובר " else "Speaker ") + letters[i % letters.length]
        }
        val out = mutableListOf<String>()
        var prev: Int? = null
        for (s in t.segments) {
            if (out.isNotEmpty() && s.speaker == prev && out.last().length < MAX_LINE_CHARS) out[out.size - 1] += " " + s.text
            else out += "${label(s.speaker!!)}: ${s.text}"
            prev = s.speaker
        }
        return out
    }

    private fun header(r: Recording, t: Transcript, hebrew: Boolean): String {
        val date = r.time.format(DateTimeFormatter.ofPattern("d MMMM yyyy", if (hebrew) Locale.forLanguageTag("he") else Locale.ENGLISH))
        return if (hebrew) "פרטי השיחה: שיחת טלפון עם ${r.title}, $date, משך ${formatTime(t.duration)} דקות."
        else "Call details: phone call with ${r.title}, $date, length ${formatTime(t.duration)}."
    }

    private class Prompts(hebrew: Boolean, val header: String) {
        val system = if (hebrew) SYSTEM_HE else SYSTEM_EN
        private val he = hebrew
        private val format = if (hebrew) FORMAT_HE else FORMAT_EN
        private val partFormat = if (hebrew) PART_FORMAT_HE else PART_FORMAT_EN

        fun single(transcript: String) =
            "$header\n\n${if (he) "תמלול השיחה:" else "Transcript:"}\n$transcript\n\n$format"

        fun part(i: Int, n: Int, text: String) =
            "$header\n\n" + (if (he) "זהו חלק $i מתוך $n של התמלול:" else "This is part $i of $n of the transcript:") +
                "\n$text\n\n$partFormat"

        fun labelPart(i: Int, notes: String) = (if (he) "### חלק $i" else "### Part $i") + "\n$notes"

        fun merge(notes: String) =
            "$header\n\n" + (if (he) "להלן פרטים מחלקים עוקבים של השיחה:" else "Here are details from consecutive parts of the call:") +
                "\n$notes\n\n$partFormat"

        fun combine(notes: String) =
            "$header\n\n" + (if (he) "להלן רשימות מכל חלקי השיחה, לפי הסדר. כתוב מהן סיכום אמיתי וקצר של כל השיחה, ושמור על שמות, תאריכים ומספרים:"
            else "Here are notes from all parts of the call, in order. Write a real, short summary of the whole call from them, keeping names, dates and numbers:") +
                "\n$notes\n\n$format"
    }
}
