package io.github.tpinchasi.perfectspouse

import android.content.Context
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

/**
 * A task of the user's that only forwarded messages are behind (WhatsApp
 * marks them to a linked device: ChatMessage.forwarded), asked once more:
 * does the one who forwarded it want the user to do it, or only share what
 * someone else is asked? (The user, 11.11.2026: a forwarded message was read
 * as the sender's own words.) Asked with what the sender wrote around it,
 * which says why they passed it on ("תראה מה המנהל שלי כותב לי" or "תוכל
 * לטפל בזה?"). The summary and the checks after it, marked and all, still
 * made the manager's requests the user's on the Mac.
 *
 * Asked so on the Mac (ForwardedMacTest, 9 cases), only a request in their
 * own words came out yes (0.79); the rest, the user's or not, at 0.27 or
 * less: whether a notice to parents or tenants is the user's isn't in the
 * words. So: kept if asked of the user, else for the user to look at
 * ("לבדיקה"), never left out.
 */
object Forwarded {
    internal const val SYSTEM = "אתה קורא הודעות בעברית שנשלחו לבעל הטלפון."
    /** Only the sender's own words, around what they passed on: do they ask it of the user? */
    private const val ASK = "{sender} העביר/ה לבעל הטלפון הודעה שמישהו אחר כתב:\n«{msg}»\n" +
        "ובמילים של {sender} עצמו/ה: {around}\n" +
        "האם {sender}, במילים שלו/ה עצמו/ה, מבקש/ת מבעל הטלפון לעשות את זה: \"{what}\"? ענה רק כן או לא."

    internal fun question(sender: String, msg: String, around: List<String>, what: String): String =
        ASK.replace("{sender}", sender).replace("{msg}", msg).replace("{what}", what)
            .replace("{around}", around.joinToString(" ") { "«$it»" })

    /** P("כן") to keep it; under it, for the user to look at. */
    private const val KEEP = 0.5f
    /** What the sender wrote around it, at most this far from it, and this many. */
    private const val AROUND_MS = 15 * 60_000L
    private const val AROUND = 3

    /** Of `items` (a chat's, with their sources: Chats.withSources), the user's tasks that only forwarded
     *  messages are behind: kept if the one who passed it on asked it of the user, else to review. */
    fun check(context: Context, a: Misheard.Asker, items: List<ParsedTask>, messages: List<ChatMessage>, owner: String, where: String): List<ParsedTask> {
        val notes = mutableListOf<String>()
        val out = decide(a, items, messages, owner, notes)
        if (notes.isNotEmpty()) Trail.note(context, "forwarded ($where):\n" + notes.joinToString("\n") { "  $it" })
        return out
    }

    internal fun decide(a: Misheard.Asker, items: List<ParsedTask>, messages: List<ChatMessage>, owner: String, notes: MutableList<String>): List<ParsedTask> {
        val me = if (owner.isBlank()) "אני" else owner.trim()
        val forwarded = messages.filter { it.forwarded }.associateBy { Chats.sourceLine(it, me) }
        if (forwarded.isEmpty()) return items
        val out = items.map { t ->
            if (t.event || t.review || !(Reminders.isMine(t.who, owner) || t.who.trim() == Chats.EVERYONE)) return@map t
            val from = t.sources.map { forwarded[it] }
            if (from.isEmpty() || from.any { it == null }) return@map t
            val first = from.first()!!
            val sender = first.sender ?: return@map t
            val around = messages.filter { m ->
                m.sender == sender && !m.forwarded && m.voice == null && m.media == null && from.any { f -> kotlin.math.abs(m.time - f!!.time) <= AROUND_MS }
            }.take(AROUND).map { it.text.replace('\n', ' ') }
            val p = if (around.isEmpty()) 0f else try {
                a.yes(SYSTEM, question(sender, from.joinToString(" ") { it!!.text.replace('\n', ' ') }, around, t.what))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "asking failed", e)
                0f
            }
            if (p >= KEEP) t
            else t.copy(review = true).also { notes += "«${t.what}»: from a forwarded message, not asked of me (%.2f) — to review".format(p) }
        }
        return out
    }

    private const val TAG = "Forwarded"
}
