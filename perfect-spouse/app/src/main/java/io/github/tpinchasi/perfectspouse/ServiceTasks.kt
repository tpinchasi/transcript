package io.github.tpinchasi.perfectspouse

import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.cancellation.CancellationException

/**
 * A service's reminders, asked about once more. When the message sets an
 * event (an appointment, a stay), whether each is needed for it, so that
 * something in it goes wrong if it isn't done; otherwise, whether the
 * message asks it of the user, so that something goes wrong if it isn't
 * (the user's approach, 25.10.2026: find the events a message declares,
 * and keep the tasks only if they're needed for them). Asked for after an
 * Airbnb booking's email gave "לשלוח הזמנה לאורחים" and "להציג פרטים
 * נוספים" (its buttons), and Google's "nothing needs doing" email "לפנות
 * ל-CodeSandbox", every run, however the summary's prompt put it. Asked on
 * their own, the Mac's Gemma told them from what a clinic's, a dentist's,
 * the post office's, the electric company's, a school's and the licensing
 * office's messages asked: 3 wrong of 40 at temperature 0 (each task alone
 * and with the others; 4 without the events), one of them "לשלוח הזמנה
 * לאורחים" asked about alone. The questions are general: no kinds of
 * services or of actions in them (asked for).
 *
 * Not asked about: events, and a reminder at the very time of one — done
 * for it, as the prompt asks ("don't eat two hours before" an appointment
 * was a real request the question lost).
 */
object ServiceTasks {
    private const val TAG = "ServiceTasks"
    private const val MAX_OUTPUT_TOKENS = 120
    private const val CONTEXT_TOKENS = 4096

    private const val SYSTEM = "אתה עוזר לסנן משימות שנכתבו מהודעות של גופים ושירותים."
    private const val ANSWER = " ענה שורה לכל מספר, בצורה \"1: כן\" או \"1: לא\", בלי הסברים."
    private const val ASKED = "לכל אחת: האם ההודעה מבקשת ממני לעשות את זה, כך שאם לא אעשה — משהו ישתבש?" + ANSWER
    private const val FOR_EVENT = "לכל אחת: האם היא נחוצה לאירוע, כך שאם לא אעשה אותה — משהו באירוע ישתבש?" + ANSWER
    private val DAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** The ones to ask about: not events, nor what's at the very time of one
     *  of the summary's events (both with a time: a day alone was a button's,
     *  "לשלוח הזמנה לאורחים", on the day of the stay). */
    internal fun asked(tasks: List<ParsedTask>): List<ParsedTask> {
        val times = tasks.filter { it.event && it.timed }.mapNotNull { it.due }.toSet()
        return tasks.filter { !it.event && !(it.timed && it.due in times) }
    }

    /** The question: the message (`lines`, as summarized), the events the summary found in it, and the reminders, numbered. */
    fun prompt(lines: List<String>, events: List<ParsedTask>, tasks: List<ParsedTask>, zone: ZoneId = ZoneId.systemDefault()): Pair<String, String> {
        fun whenOf(e: ParsedTask) = e.due?.let { ", " + Instant.ofEpochMilli(it).atZone(zone).format(if (e.timed) DAY_TIME else DAY) }.orEmpty()
        return SYSTEM to "ההודעה:\n" + lines.filterNot { it.startsWith("---") }.joinToString("\n") +
            (if (events.isEmpty()) "" else "\n\nהאירועים בה:\n" + events.joinToString("\n") { "- " + it.what + whenOf(it) }) +
            "\n\nמה שנכתב ממנה כמשימות שלי:\n" + tasks.mapIndexed { i, t -> "${i + 1}. ${t.what}" }.joinToString("\n") +
            "\n\n" + (if (events.isEmpty()) ASKED else FOR_EVENT)
    }

    /** The numbers answered "לא". */
    internal fun refused(reply: String): Set<Int> = reply.lines().mapNotNull { l ->
        val m = Regex("""^\W*(\d+)\W*[:.)-]\s*\**\s*(כן|לא|yes|no)""", RegexOption.IGNORE_CASE).find(l.trim()) ?: return@mapNotNull null
        m.groupValues[1].toInt().takeIf { m.groupValues[2].lowercase() in setOf("לא", "no") }
    }.toSet()

    /** `tasks` without the reminders the message doesn't ask for; all of them if asking fails. */
    fun check(s: Summarizer, lines: List<String>, tasks: List<ParsedTask>): List<ParsedTask> {
        val asked = asked(tasks)
        if (asked.isEmpty()) return tasks
        val (system, user) = prompt(lines, tasks.filter { it.event }, asked)
        val no = try {
            refused(s.ask(system, user, MAX_OUTPUT_TOKENS, CONTEXT_TOKENS, temperature = 0f))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "asking failed", e)
            return tasks
        }
        val dropped = asked.filterIndexed { i, _ -> i + 1 in no }.toSet()
        if (dropped.isNotEmpty()) Log.i(TAG, "not asked for: ${dropped.size} of ${asked.size}")
        return tasks.filterNot { it in dropped }
    }
}
