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
 * - Asked to do, with one person: a task of the user's that only their
 *   messages are behind (none of the user's own) is asked once more: is it
 *   something to remember and do, not only to answer? (P("כן") at least
 *   0.5.) With the user's replies missing (notifications only), a question
 *   became the user's task (3.11.2026): "מה הכוונה השיעור השני שם? איפה?"
 *   made "להבין את הכוונה של השיעור השני". On the Mac, of 56: every request
 *   at 0.93 or more, every question or bit of news at 0.28 or less. Asked as
 *   the who question above, the questions came out yes too (up to 0.99), and
 *   asked so, the writer's own plans do (0.98): two questions, not one.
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
    private const val TO_DO = "{sender} כתב/ה לבעל הטלפון: \"{msg}\"\nהאם {sender} מבקש/ת מבעל הטלפון לעשות את זה: \"{what}\" — משהו שצריך לזכור ולעשות, לא רק לענות בהודעה? ענה רק כן או לא."
    /** P("כן") under this: not something to do. */
    private const val MIN_TO_DO = 0.5f
    /** A group's, of everyone or the user's: is it on each of them? (Asked as "does it ask the owner or
     *  everyone to do it", "מישהו יכול להקפיץ את יואב מחר?" and "יש למישהו המלצה…" were yes.) */
    private const val EVERYONES = "{sender} כתב/ה בקבוצת הוואטסאפ \"{group}\": \"{msg}\"\nהאם כל אחד מחברי הקבוצה צריך לעשות את זה: \"{what}\"? ענה רק כן או לא."
    /** A group's message that names the user: is it asked of them? */
    private const val NAMED = "{sender} כתב/ה בקבוצת הוואטסאפ \"{group}\": \"{msg}\"\nבעל הטלפון הוא {owner}. האם {sender} מבקש/ת מבעל הטלפון לעשות את זה: \"{what}\" — משהו שצריך לזכור ולעשות, לא רק לענות? ענה רק כן או לא."
    /** P("כן") under these: not to do. On the Mac, of 17: what's on everyone at 0.51 or more, a question,
     *  thanks or an offer at 0.15 or less; asked of the user by name at 0.98, thanked by name 0.05. */
    private const val MIN_EVERYONES = 0.35f
    private const val MIN_NAMED = 0.5f
    private const val EVENT_GROUP = "{sender} כתב/ה בקבוצת הוואטסאפ \"{group}\": \"{msg}\"\nהאם \"{what}\" הוא אירוע שעוד לא היה, שחברי הקבוצה או ילדיהם משתתפים בו או מוזמנים אליו — ולא רק משהו ש{sender} מספר/ת עליו? ענה רק כן או לא."
    private const val EVENT_ONE = "{sender} כתב/ה לבעל הטלפון: \"{msg}\"\nהאם \"{what}\" הוא אירוע שעוד לא היה, שבעל הטלפון או בני ביתו משתתפים בו או מוזמנים אליו — ולא רק משהו ש{sender} מספר/ת עליו? ענה רק כן או לא."
    /** P("כן") under this: only told of. On the Mac, of 17: the user's, their family's or the group's
     *  at 0.61 or more; the writer's own, others', past ones at 0.27 or less. */
    private const val MIN_EVENT = 0.4f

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

    /** Of a chat with one person, a task of the user's from their messages alone: is it something to do
     *  (false: leave it out)? null: not asked — the user's own message is behind it, or it isn't theirs. */
    internal fun toDo(a: Misheard.Asker, t: ParsedTask, owner: String): Boolean? {
        if (t.event || !Reminders.isMine(t.who, owner) || t.sources.isEmpty()) return null
        val me = owner.trim()
        val lines = t.sources.map(::split)
        if (lines.any { (w, _) -> w.isEmpty() || w == "אני" || w == me }) return null
        val sender = lines.first().first
        val msg = lines.joinToString(" ") { it.second }
        return a.yes(SYSTEM_ONE, TO_DO.replace("{sender}", sender).replace("{msg}", msg).replace("{what}", t.what)) >= MIN_TO_DO
    }

    /** Of a group, a task of the user's or everyone's from others' messages alone: is it something to do
     *  (false: leave it out)? Asked of the user if the message names them, else on each member. null: not asked. */
    internal fun toDoInGroup(a: Misheard.Asker, t: ParsedTask, group: String, owner: String): Boolean? {
        val everyone = t.who.trim() == Chats.EVERYONE
        if (t.event || !(everyone || Reminders.isMine(t.who, owner)) || t.sources.isEmpty()) return null
        val me = owner.trim()
        val lines = t.sources.map(::split)
        if (lines.any { (w, _) -> w.isEmpty() || w == "אני" || w == me }) return null
        val msg = lines.joinToString(" ") { it.second }
        val first = me.substringBefore(' ')
        val named = !everyone && first.isNotEmpty() && Regex("""(?<!\p{L})${Regex.escape(first)}(?!\p{L})""").containsMatchIn(msg)
        val q = (if (named) NAMED else EVERYONES).replace("{sender}", lines.first().first).replace("{group}", group)
            .replace("{owner}", me).replace("{msg}", msg).replace("{what}", t.what)
        return a.yes(SYSTEM, q) >= if (named) MIN_NAMED else MIN_EVERYONES
    }

    /** An event from others' messages: one that hasn't been, that the user or theirs (a group: its members
     *  or their children) take part in — not one told of (false: leave it out)? null: not asked. */
    internal fun attended(a: Misheard.Asker, t: ParsedTask, chat: Chat, owner: String): Boolean? {
        if (!t.event || t.sources.isEmpty()) return null
        val me = owner.trim()
        val lines = t.sources.map(::split)
        if (lines.any { (w, _) -> w.isEmpty() || w == "אני" || w == me }) return null
        val q = (if (chat.group) EVENT_GROUP else EVENT_ONE).replace("{sender}", lines.first().first).replace("{group}", chat.name)
            .replace("{msg}", lines.joinToString(" ") { it.second }).replace("{what}", t.what)
        return a.yes(if (chat.group) SYSTEM else SYSTEM_ONE, q) >= MIN_EVENT
    }

    /** Who's to do each (a group; one person), and, with one person, whether it's to do at all. */
    internal fun sure(a: Misheard.Asker, items: List<ParsedTask>, chat: Chat, owner: String, notes: MutableList<String>): List<ParsedTask> =
        items.mapNotNull { t ->
            try {
                // Its words aren't kept in the trail: left out, they're nowhere else either.
                if (!chat.service && attended(a, t, chat, owner) == false) null.also { notes += "an event of ${t.what.split(' ').size} words: only told of — left out" }
                else if (chat.group) {
                    val whose = doer(a, t, chat.name, owner)?.let { who -> notes += "«${t.what}»: ${who}'s, not the user's"; t.copy(who = who) } ?: t
                    if (toDoInGroup(a, whose, chat.name, owner) == false) null.also { notes += "a task of ${whose.what.split(' ').size} words: not asked of the group — left out" } else whose
                } else {
                    val mine = doerWith(a, t, chat.name, owner)?.let { me -> notes += "«${t.who}: ${t.what}»: asked of the user — mine"; t.copy(who = me) } ?: t
                    // A service's are asked by ServiceTasks.
                    // Its words aren't kept in the trail: left out, they're nowhere else either.
                    if (!chat.service && toDo(a, mine, owner) == false) null.also { notes += "a task of ${mine.what.split(' ').size} words: only to answer, or news — left out" } else mine
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking who failed", e)
                t
            }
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
        val whose = sure(Misheard.asker(s), settled, chat, owner, notes)
        val eventDays = saved.filter { it.event }.mapNotNull { e -> (e.at ?: e.due)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }.toSet()
        val out = undated(whose, day, eventDays, zone) { notes += it }
        if (notes.isNotEmpty()) Trail.note(context, "messages' tasks (${chat.name}):\n" + notes.joinToString("\n") { "  $it" })
        return out
    }
}
