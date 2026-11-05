package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Requests said to the phone's owner at home, out loud ("היי תומר, אני
 * צריכה שתוריד את הזבל"; asked for, 28.10.2026), heard by ListenService: a
 * sentence that starts with the owner's name, in the voice of someone the
 * owner chose (Voices). A request to do something becomes the owner's task,
 * on the page of whoever asked; a question, a call to come now, or talk
 * ("תומר איפה אתה") is left. Nothing of it is kept but the task and the
 * sentence it came from (ChatTask.sources).
 *
 * Gemma decides, asked first only whether it's a request (P("כן"), as
 * Misheard asks), then what and when, as a reminder said is read
 * (VoiceReminder: the same "מה/מתי" lines, the same dates written next to
 * "מחר").
 */
object VoiceRequests {
    private const val TAG = "VoiceRequests"
    /** P("כן") at least this: a request. */
    private const val MIN_YES = 0.5f

    private const val SYSTEM = "אתה קורא משפטים שאנשים אומרים בבית לבעל הטלפון."
    private const val ASKS = """{person} אמר/ה בבית ל{owner}, בעל הטלפון (תמלול אוטומטי; ייתכנו בו מילים שגויות, ובמיוחד השם בהתחלה):
"{text}"
האם {person} מבקש/ת מ{owner} לעשות משהו — משימה שצריך לזכור ולעשות? שאלה, קריאה לבוא עכשיו, או סתם דיבור — אינם משימה. ענה רק כן או לא."""
    private const val WHAT = """עכשיו: {now}.
{person} ביקש/ה מ{owner} (תמלול אוטומטי, ייתכנו בו מילים שגויות):
"{text}"

כתוב בדיוק שתי שורות, כל אחת עם הכותרת שלה, בלי שום דבר נוסף:
מה: מה {owner} צריך לעשות, בקצרה וכמו שנאמר, בצורת ״ל…״, בלי המועד ובלי השם שלו.
מתי: YYYY-MM-DD HH:MM; או YYYY-MM-DD אם נאמר יום בלי שעה; או 0 אם לא נאמר מתי — לא השעה של עכשיו. ליד מילים כמו "מחר", "ביום שלישי" או "בעוד שעה" כתוב בסוגריים מרובעים המועד שלהן — העתק אותו משם; כשכתובים שם שני תאריכים, המילה יכולה להתכוון לשניהם — בחר את זה שמתאים למה שנאמר.

לדוגמה, ל"{owner}, אל תשכח מחר [{tomorrow}] לקחת את המכתבים מהדואר":
מה: לקחת את המכתבים מהדואר
מתי: {tomorrow}"""

    private val NOW = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd, HH:mm", Locale.forLanguageTag("he"))

    /** What's to be done, and when (`due` null: no time said). */
    data class Request(val what: String, val due: Long?, val timed: Boolean)

    /** The owner as a sentence said to them names them: their first name. */
    internal fun firstName(owner: String) = owner.trim().substringBefore(' ').ifEmpty { "בעל הטלפון" }

    /** P("כן") that `text` asks `owner` to do something: [MIN_YES] and up, a request (the agents' Checker too). */
    internal fun asks(a: Misheard.Asker, person: String, owner: String, text: String): Float =
        a.yes(SYSTEM, ASKS.replace("{person}", person).replace("{owner}", firstName(owner)).replace("{text}", text))

    internal fun isRequest(p: Float) = p >= MIN_YES

    /** `person` asked `owner` to do something in `text`: what, or null if it isn't a request. */
    fun understand(a: Misheard.Asker, person: String, owner: String, text: String, now: ZonedDateTime = ZonedDateTime.now(), log: (String) -> Unit = {}): Request? {
        val me = firstName(owner)
        fun fill(s: String, t: String) = s.replace("{person}", person).replace("{owner}", me).replace("{text}", t)
        val yes = asks(a, person, owner, text)
        log("a request? P(כן) ${"%.2f".format(yes)}")
        if (!isRequest(yes)) return null
        val tomorrow = now.toLocalDate().plusDays(1).toString()
        val reply = a.ask(SYSTEM, fill(WHAT, VoiceReminder.annotate(text, now)).replace("{now}", now.format(NOW)).replace("{tomorrow}", tomorrow), 80)
        val parsed = VoiceReminder.parse(reply, emptyList(), text, now.zone, now)
        // A time only if one was said (as a call's tasks, CallTasks): "להביא את המפתחות מהשולחן" came
        // dated that day on the emulator (30.10.2026), nothing said of when.
        val d = if (CallTasks.saysWhen(text, now.toLocalDate())) parsed else parsed.copy(due = null, timed = false)
        log("  -> «${d.what}»" + (d.due?.let { " · " + VoiceReminder.whenText(d) } ?: ""))
        return Request(d.what, d.due, d.timed)
    }

    /** Heard and from `person`'s voice: made a task if it's a request, and notified; true if it was. */
    fun handle(context: Context, person: String, text: String, similarity: Float): Boolean {
        val file = Models.summaryModelFile(context) ?: return false.also { Log.i(TAG, "no summary model yet") }
        val owner = Listen.name(context)
        val voice = "$person's voice (${"%.2f".format(similarity)})"
        val notes = mutableListOf<String>()
        val r = try {
            val s = Summarizer(context, file, Device.summaryThreads())
            // Today's, or the Assistant's (agents, a beta in מתקדם).
            io.github.tpinchasi.perfectspouse.agents.Agents.voice(context, s, person, owner, text, notes) {
                understand(Misheard.asker(s), person, owner, text) { notes += it }
            }
        } catch (e: Exception) {
            Log.w(TAG, "couldn't read it", e)
            notes += "failed: ${e.message}"
            null
        }
        if (r == null) {
            // Not a request: its words aren't kept, the trail's two weeks included (as PRIVACY.md says).
            Trail.note(context, "voice request, left: ${text.split(Regex("\\s+")).size} words, $voice\n" + notes.joinToString("\n") { "  $it" })
            return false
        }
        val t = Chats.addVoiceTask(context, person, r.what, r.due, r.timed, "$person: $text")
        Jobs.changes.value++
        Trail.note(context, "voice request, a task: «$text», $voice\n" + notes.joinToString("\n") { "  $it" })
        ListenService.notifyTask(context, person, t)
        return true
    }
}
