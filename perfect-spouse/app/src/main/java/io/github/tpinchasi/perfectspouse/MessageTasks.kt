package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException

/**
 * The messages' tasks, checked against the messages they came from
 * (ParsedTask.sources, Chats.withSources), as a call's are (CallTasks):
 *
 * - Who, in a group: a task the summary made the user's is asked about on
 *   its own — "the phone's owner, whoever wrote it, or everyone?" A parent's
 *   question to the class's group ("מישהו יודע במקרה … מהיכן הם אמורים
 *   להביא את חלקי המדידה???") became the user's task "לבדוק מה להביא
 *   לשיעורי בית" (29.10.2026), though the prompt says a question to the
 *   whole group is everyone's. 8 of 8 right on the Mac.
 * - Who, with one person: a task the summary made theirs, asked about their
 *   message it came from — do they ask the phone's owner to do it? (P("כן")
 *   at least 0.8: of 36 on the Mac, every request at 0.93 or more, and what
 *   they'll do themselves at 0.68 or less; asked to pick "them or the
 *   owner", it gave the owner 6 of theirs.) "תכין גחנון היום בארבע", from
 *   his wife, was made hers (30.10.2026): on her page, not on בית or in a
 *   notification.
 * - When: kept if a message it came from says a day or an hour, or it's the
 *   day of an event (of these messages, or saved); otherwise none — that
 *   task was dated the day of the message, and late as it was made.
 */
object MessageTasks {
    private const val TAG = "MessageTasks"
    private const val SYSTEM = "אתה קורא הודעות בקבוצות וואטסאפ בעברית."
    private const val WHO = "{sender} כתב/ה בקבוצת הוואטסאפ \"{group}\": \"{msg}\"\nמי צריך לעשות את זה: \"{what}\"? ענה רק \"בעל הטלפון\", \"{sender}\" או \"כולם\"."
    private const val SYSTEM_ONE = "אתה קורא הודעות בעברית שנשלחו לבעל הטלפון."
    private const val ASKS = "{sender} כתב/ה לבעל הטלפון: \"{msg}\"\nהאם {sender} מבקש/ת מבעל הטלפון לעשות את זה: \"{what}\"? ענה רק כן או לא."
    /** P("כן") at least this: asked of the owner. */
    private const val MIN_ASKS = 0.8f

    /** A source line ("who: text") split. */
    private fun split(line: String) = line.substringBefore(": ", "").trim() to line.substringAfter(": ", line).trim()

    /** Who's to do `t`, asked about the group message it came from; null: as it is. */
    internal fun doer(a: Misheard.Asker, t: ParsedTask, group: String, owner: String): String? {
        if (t.event || !Reminders.isMine(t.who, owner)) return null
        val me = owner.trim()
        val (sender, msg) = t.sources.map(::split).firstOrNull { (who, _) -> who.isNotEmpty() && who != "אני" && who != me } ?: return null
        val r = a.ask(SYSTEM, WHO.replace("{sender}", sender).replace("{group}", group).replace("{msg}", msg).replace("{what}", t.what), 10).trim().trim('"', '.')
        val first = me.substringBefore(' ')
        return when {
            "בעל הטלפון" in r -> null
            "כולם" in r -> Chats.EVERYONE
            // Before the owner's name: "עינת אמא של תומר" has it too.
            r.startsWith(sender.substringBefore(' ')) -> sender
            first.isNotEmpty() && first in r -> null
            else -> null
        }
    }

    /** Whether `a` and `b` name the same person: the same, or the same first name. */
    private fun same(a: String, b: String) = a == b || a.substringBefore(' ') == b.substringBefore(' ')

    /** Who's to do `t`, in a chat with `person` alone: "אני" if the summary made it theirs and asked, it's the owner's; null: as it is. */
    internal fun doerWith(a: Misheard.Asker, t: ParsedTask, person: String, owner: String): String? {
        val who = t.who.trim()
        if (t.event || Reminders.isMine(who, owner) || who == Chats.EVERYONE) return null
        val me = owner.trim()
        val (sender, msg) = t.sources.map(::split).firstOrNull { (w, _) -> w.isNotEmpty() && w != "אני" && w != me } ?: return null
        // Theirs, by the summary; someone else named keeps it.
        if (!same(who, sender) && !same(who, person)) return null
        val p = a.yes(SYSTEM_ONE, ASKS.replace("{sender}", sender).replace("{msg}", msg).replace("{what}", t.what))
        return if (p >= MIN_ASKS) "אני" else null
    }

    /** The tasks with no time said for them, undated. `eventDays`: of these messages' events and the saved ones. */
    internal fun undated(items: List<ParsedTask>, day: LocalDate, eventDays: Set<LocalDate>, zone: ZoneId = ZoneId.systemDefault(), log: (String) -> Unit = {}): List<ParsedTask> {
        val days = eventDays + items.filter { it.event }.mapNotNull { e -> e.due?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }
        return items.map { t ->
            if (t.event || t.due == null || t.sources.isEmpty()) return@map t
            val tDay = Instant.ofEpochMilli(t.due).atZone(zone).toLocalDate()
            if (tDay in days || t.sources.any { CallTasks.saysWhen(split(it).second, day) }) return@map t
            log("«${t.who}: ${t.what}»: no time said for it — undated")
            t.copy(due = null, timed = false)
        }
    }

    fun check(context: Context, s: Summarizer, items: List<ParsedTask>, chat: Chat, saved: List<ChatTask>, owner: String, day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<ParsedTask> {
        if (items.isEmpty()) return items
        val notes = mutableListOf<String>()
        // A day's name said on that day, left by the model with both days.
        val saidAt = chat.messages.lastOrNull()?.time ?: System.currentTimeMillis()
        val settled = items.map { t -> Chats.settle(t, saidAt, t.sources.map { split(it).second }) }
        val a = Misheard.asker(s)
        val whose = settled.map { t ->
            try {
                if (chat.group) doer(a, t, chat.name, owner)?.let { who -> notes += "«${t.what}»: ${who}'s, not the user's"; t.copy(who = who) } ?: t
                else doerWith(a, t, chat.name, owner)?.let { me -> notes += "«${t.who}: ${t.what}»: asked of the user — mine"; t.copy(who = me) } ?: t
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking who failed", e)
                t
            }
        }
        val eventDays = saved.filter { it.event }.mapNotNull { e -> (e.at ?: e.due)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }.toSet()
        val out = undated(whose, day, eventDays, zone) { notes += it }
        if (notes.isNotEmpty()) Trail.note(context, "messages' tasks (${chat.name}):\n" + notes.joinToString("\n") { "  $it" })
        return out
    }
}
