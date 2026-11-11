package io.github.tpinchasi.perfectspouse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * "על מה להתריע לך?" (ContactProfile.alertAbout; asked for, 10.11.2026:
 * "contacts I don't want tasks or events from, only notifications for
 * topics I'm interested in, that jump at me when found"). Per person, in
 * their settings, the third of three questions (the user, 11.11.2026): off
 * by default, and when on, to be written, in the user's words; topics their
 * messages are about are offered to add ([suggest]).
 *
 * Their messages are summarized as anyone's, when they go quiet a minute
 * (ChatSummaryJob), and kept on their page, with tasks and events unless
 * those are off (ContactProfile.noTasks, noEvents).
 * Before the summary, each topic is looked for in the new messages, as
 * "רק מה שביקשתי לדעת" did (Watch: the model gives the numbers of the
 * messages about it; asked so, it found all of them on the Mac, quoting
 * them as written). What they wrote that's found (not the user's own) is
 * one alert for the burst, heads-up, on its own channel; "לא בנושא" on it
 * ([OffTopic]) keeps those messages as examples of what their topics
 * aren't, given with the question from then on. A call with them is looked
 * through the same way.
 */
object TopicAlerts {
    const val CHANNEL = "topics"
    private const val PREFS = "topic_alerts"
    /** Alerts kept per person, newest last (their page's "התראות"). */
    private const val MAX_ALERTS = 50
    /** Examples of what a topic isn't, newest last. */
    private const val MAX_OFF = 8
    /** The answer is numbers. */
    private const val MAX_NUMBERS = 200
    /** Topics offered. */
    private const val MAX_SUGGESTED = 8
    /** What they wrote lately, to offer topics from. */
    const val SUGGEST_DAYS = 14

    data class Alert(val at: Long, val topic: String, val line: String)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(context: Context, person: String): JSONObject =
        prefs(context).getString(person, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    @Synchronized
    private fun change(context: Context, person: String, edit: (JSONObject) -> Unit) {
        val o = load(context, person)
        edit(o)
        prefs(context).edit().putString(person, o.toString()).apply()
    }

    private fun strings(a: JSONArray?): List<String> = a?.let { (0 until it.length()).map { i -> it.getString(i) } }.orEmpty()

    /** When the message `line` (a line of Chats.summaryInput: "who: text") was sent, of `messages`; null: not found. */
    fun timeOf(line: String, messages: List<ChatMessage>): Long? {
        val text = line.substringAfter(": ", line).trim()
        return messages.lastOrNull { m ->
            val said = (m.voice?.transcript ?: m.text).trim()
            said.isNotEmpty() && (text.contains(said.take(60)) || said.contains(text.take(60)))
        }?.time
    }

    /** `person`'s alerts, newest first. */
    fun alerts(context: Context, person: String): List<Alert> {
        val a = load(context, person).optJSONArray("alerts") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Alert(it.getLong("at"), it.getString("topic"), it.getString("line")) }.reversed()
    }

    /** `alerts` kept, but not one already alerted (the same messages summarized again, "לסכם מחדש"); returns the new ones. */
    private fun add(context: Context, person: String, alerts: List<Alert>): List<Alert> {
        var added = emptyList<Alert>()
        change(context, person) { o ->
            val a = o.optJSONArray("alerts") ?: JSONArray()
            val had = (0 until a.length()).map { a.getJSONObject(it) }.map { it.getString("topic") to it.getString("line") }.toSet() +
                strings(o.optJSONArray("told")).map { it.substringBefore('\u0001') to it.substringAfter('\u0001') }
            added = alerts.filter { (it.topic to it.line) !in had }.distinctBy { it.topic to it.line }
            added.forEach { a.put(JSONObject().put("at", it.at).put("topic", it.topic).put("line", it.line)) }
            o.put("alerts", JSONArray((0 until a.length()).map { a.get(it) }.takeLast(MAX_ALERTS)))
            // Told of, even once off the list: not again (a message is its sender's and words; the same words again later are rare).
            o.put("told", JSONArray((strings(o.optJSONArray("told")) + added.map { it.topic + "\u0001" + it.line }).distinct().takeLast(MAX_TOLD)))
        }
        return added
    }

    /** Alerts remembered as told, per person. */
    private const val MAX_TOLD = 500
    /** Where what's not on topic is kept (offTopic). */
    private const val OFF = "*"

    /** What `topic` isn't, as the user said ("לא בנושא"). Kept for the person, not the words: what's
     *  written is edited (ContactProfile.alertAbout), what it isn't stays. */
    fun offTopic(context: Context, person: String, @Suppress("UNUSED_PARAMETER") topic: String): List<String> =
        strings(load(context, person).optJSONObject("off")?.optJSONArray(OFF))

    /** "לא בנושא": `line` kept as what `topic` isn't, and its alert gone. */
    fun markOffTopic(context: Context, person: String, topic: String, line: String) = change(context, person) { o ->
        val off = o.optJSONObject("off") ?: JSONObject()
        off.put(OFF, JSONArray((strings(off.optJSONArray(OFF)) + line).distinct().takeLast(MAX_OFF)))
        o.put("off", off)
        val a = o.optJSONArray("alerts") ?: JSONArray()
        o.put("alerts", JSONArray((0 until a.length()).map { a.getJSONObject(it) }.filterNot { it.getString("topic") == topic && it.getString("line") == line }))
    }

    /** Topics offered for `person`, found in their messages ([suggest]); null: not looked for yet. */
    fun suggested(context: Context, person: String): List<String>? =
        load(context, person).takeIf { it.has("suggested") }?.let { strings(it.optJSONArray("suggested")) }

    fun saveSuggested(context: Context, person: String, topics: List<String>) = change(context, person) { it.put("suggested", JSONArray(topics)) }

    /** Forgotten with the person (People.forget, Chats.delete). */
    fun forget(context: Context, person: String) = prefs(context).edit().remove(person).apply()

    // ---- The questions ----

    private const val SYSTEM = "אתה עובר על הודעות ומוצא בהן בדיוק את מה שהמשתמש ביקש שיתריעו לו עליו. כתוב בעברית בלבד."

    /** Which of the numbered messages are about `topic`; `off`: messages the user said aren't. */
    internal fun prompt(topic: String, where: String, numbered: List<String>, off: List<String>): Pair<String, String> =
        SYSTEM to """ההודעות $where, ממוספרות:
${numbered.joinToString("\n")}

הנושא שביקשתי התראה עליו: "${topic.trim()}".""" +
            (if (off.isEmpty()) "" else "\nהודעות כמו אלה אינן בנושא הזה:\n" + off.joinToString("\n") { "- $it" }) + """
עבור על כל ההודעות, אחת אחת, וכתוב את המספרים של ההודעות שעוסקות בנושא הזה, מופרדים בפסיקים. בלי שום דבר נוסף. אם אין — 0."""

    /** The messages of `lines` (Chats.summaryInput's) about `topic`, as written. `ask`: (system, user) → reply. */
    fun find(topic: String, where: String, lines: List<String>, off: List<String>, ask: (String, String) -> String): List<String> =
        Watch.parts(lines).flatMap { part ->
            val (numbered, byNumber) = Watch.numbered(part)
            if (byNumber.isEmpty()) return@flatMap emptyList()
            val (system, user) = prompt(topic, where, numbered, off)
            Watch.picked(ask(system, user), byNumber)
        }.distinct()

    /** Each topic looked for in `lines`: (topic, message) for each found; a message about two topics is under both
     *  ("SanDisk ב-880" is about מניות and SanDisk: under the first only, the alert said only "מניות"). */
    fun look(topics: List<String>, where: String, lines: List<String>, off: (String) -> List<String>, ask: (String, String) -> String): List<Pair<String, String>> =
        topics.flatMap { topic -> find(topic, where, lines, off(topic), ask).map { topic to it } }

    private const val SUGGEST = """על מה בדיוק מדברים בהודעות האלה? כתוב עד $MAX_SUGGESTED נושאים שחוזרים בהן, כל אחד במילה עד שלוש מילים, בשם שבו קוראים לו בהודעות עצמן — הדבר המסוים שמדברים עליו, לא קטגוריה כללית. שורה לכל נושא, בלי מספרים ובלי הסברים. בלי ברכות, שיחות חולין ורגשות."""

    /** What `lines` are about, to offer as topics. */
    fun suggest(where: String, lines: List<String>, ask: (String, String) -> String): List<String> {
        // The last part: the latest messages, as much as one question takes.
        val part = Watch.parts(lines).lastOrNull() ?: return emptyList()
        val reply = ask(SYSTEM, "ההודעות $where:\n" + part.joinToString("\n") + "\n\n" + SUGGEST)
        return parseSuggested(reply)
    }

    internal fun parseSuggested(reply: String): List<String> =
        // A line of the messages' shape ("תומר עקירב: סנדיסק", as the model wrote them on the Mac): the topic after it.
        reply.lines().map { it.trim().trimStart('-', '*', '•', ' ').replace(Regex("""^\d+[.)]\s*"""), "").substringAfterLast(": ").trim().trim('"', '״', '.') }
            .filter { it.isNotEmpty() && it.split(' ').size <= 4 && !Chats.isNothing(it) }
            .distinct().take(MAX_SUGGESTED)

    /** Where the messages are, for the questions. */
    fun where(chat: Chat) = if (chat.group) "בקבוצה \"${chat.name}\"" else "עם ${chat.name}"

    // ---- On the phone ----

    /** `lines` of `person`'s (new messages, or a call) looked through for their topics; each found is alerted. */
    fun check(context: Context, s: Summarizer, person: String, chat: Chat, profile: ContactProfile, lines: List<String>, at: (String) -> Long) {
        if (!profile.alertsOn || lines.isEmpty()) return
        val found = theirs(look(listOf(profile.alertAbout.trim()), where(chat), lines, { offTopic(context, person, it) }) { system, user ->
            s.ask(system, user, MAX_NUMBERS, Summarizer.CONTEXT_TOKENS)
        })
        Trail.note(context, "topics ($person): ${found.size} of theirs found" +
            found.groupingBy { it.first }.eachCount().entries.joinToString("") { "; ${it.key}: ${it.value}" })
        if (found.isEmpty()) return
        val alerts = add(context, person, found.map { (topic, line) -> Alert(at(line), topic, line) })
        if (alerts.isNotEmpty()) notify(context, person, alerts)
    }

    /** What they wrote, not the user ("אני: …"): the user knows what they said themselves. A day's
     *  burst on the Mac (4.11.2026, 110 messages) was 40 alerts with the user's own. */
    internal fun theirs(found: List<Pair<String, String>>): List<Pair<String, String>> = found.filterNot { it.second.startsWith("אני: ") }

    private fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "התראות על נושאים", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "כשמישהו שבחרת מדבר על נושא שביקשת"
            },
        )
    }

    /** The lines shown in one alert; the rest are on their page. */
    private const val SHOWN = 4

    /** One alert for what was found together (a burst of their messages), not one a message. */
    private fun notify(context: Context, person: String, alerts: List<Alert>) {
        channel(context)
        val id = 7_000_000 + ((person + alerts.first().line).hashCode() and 0xFFFFF)
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_CHAT, person),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val off = PendingIntent.getBroadcast(
            context, id,
            Intent(context, OffTopic::class.java).putExtra(OffTopic.EXTRA_PERSON, person)
                .putStringArrayListExtra(OffTopic.EXTRA_TOPIC, ArrayList(alerts.map { it.topic }))
                .putStringArrayListExtra(OffTopic.EXTRA_LINE, ArrayList(alerts.map { it.line })).putExtra(OffTopic.EXTRA_NOTIFICATION, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // In a chat with one person, their name is in the title: the lines without it.
        val lines = alerts.map { it.line }.distinct().map { l -> if (l.startsWith("$person: ")) l.removePrefix("$person: ") else l }
        val text = lines.take(SHOWN).joinToString("\n") + if (lines.size > SHOWN) "\n+ עוד ${lines.size - SHOWN}" else ""
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(alerts.map { it.topic }.distinct().joinToString(", ") + " · " + Dates.bidi(person))
            .setContentText(lines.first())
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .addAction(Notification.Action.Builder(null, "לפתוח", open).build())
            .addAction(Notification.Action.Builder(null, "לא בנושא", off).build())
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    /** "לא בנושא" on an alert. */
    class OffTopic : BroadcastReceiver() {
        companion object {
            const val EXTRA_PERSON = "person"
            const val EXTRA_TOPIC = "topic"
            const val EXTRA_LINE = "line"
            const val EXTRA_NOTIFICATION = "notification"
        }

        override fun onReceive(context: Context, intent: Intent) {
            val person = intent.getStringExtra(EXTRA_PERSON) ?: return
            val topics = intent.getStringArrayListExtra(EXTRA_TOPIC) ?: return
            val lines = intent.getStringArrayListExtra(EXTRA_LINE) ?: return
            intent.getIntExtra(EXTRA_NOTIFICATION, 0).takeIf { it != 0 }?.let { context.getSystemService(NotificationManager::class.java).cancel(it) }
            topics.zip(lines).forEach { (topic, line) -> markOffTopic(context, person, topic, line) }
            Jobs.changes.value++
        }
    }
}
