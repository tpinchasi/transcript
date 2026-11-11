package io.github.tpinchasi.perfectspouse

import android.content.Context
import org.json.JSONObject

/** What the user tells the app about one of the people they follow, in their
 *  own words, to steer that person's summaries (Summarizer). */
data class ContactProfile(
    /** Who they are: "אשתי. עובדת בהייטק, ויש לנו שני ילדים". Goes into the
     *  summary prompt: without it, the model sometimes gave a reminder to the
     *  wrong person (Call Transcripts' README). */
    val about: String = "",
    /** What summaries should cover: "only money and deadlines". */
    val focus: String = "",
    /** What to be reminded about: "payments I have to make, documents they ask for". */
    val remind: String = "",
    /** "אשתי", "אמא", … as chosen when they were added (RelationshipChips). */
    val relationship: String = "",
    /** What of theirs to show: a busy group's every summary is noise. */
    val show: Show = Show.ALL,
    /** What they ask the user to buy goes on the shopping list (Shopping),
     *  not into reminders: a list they send, "תקנה חלב בדרך". */
    val shopping: Boolean = false,
    /** A group's: the family members it's about (Family), by name: "הורי
     *  כיתה ג׳2" is נועה's class. */
    val family: List<String> = emptyList(),
    /** The calendar their events go into (CalendarSync), by its id on the phone; null: none. */
    val calendar: Long? = null,
    /** Their Google address, to invite them to a sharing group (Sharing.invite): picked from
     *  their contact card or typed; Android shows the app no more than what's picked. */
    val email: String = "",
    /** What a family member (Kinds' family) is called in messages and sheets
     *  ("עופרי", "נועל׳ה"): their contact's name often isn't ("חיים שלי"). */
    val nicknames: List<String> = emptyList(),
    /** "משימות ואירועים" turned off: none from them (the user, 11.11.2026: both on by default, each
     *  turned off on its own). Said under their name, unlike the "what to show" modes that went quiet
     *  unseen (28.10.2026). */
    val noTasks: Boolean = false,
    /** "התראות על נושאים" turned off (TopicAlerts): on by default, alerting once there are [topics]. */
    val noTopicAlerts: Boolean = false,
    /** What to be alerted of when their messages or calls are about it, in the user's words ("מניות", "SanDisk"). */
    val topics: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = about.isBlank() && focus.isBlank() && remind.isBlank() && show == Show.ALL && !shopping && family.isEmpty() && calendar == null &&
        email.isBlank() && nicknames.isEmpty() && !noTasks && !noTopicAlerts && topics.isEmpty()

    /** Their messages and calls are looked through for topics (TopicAlerts): on, with a topic to look for. */
    val alertsOn: Boolean get() = !noTopicAlerts && topics.isNotEmpty()

    /** No reminders or events from them: chosen ("רק סיכומים", an alert), or
     *  said in "על מה להזכיר לך" ("בלי התראות", "לא להזכיר כלום"). */
    val noReminders: Boolean get() = show == Show.SUMMARIES || show == Show.ALERT || noTasks || Watch.saysNone(remind)

    /** Where a summary of theirs appears: "מה חדש" and its notification (it's
     *  always on their page). */
    enum class Show {
        /** Every summary, with its reminders. */
        ALL,
        /** A summary only when it brought the user a reminder or an event. */
        MINE,
        /** Summaries, without reminders. */
        SUMMARIES,
        /** Only what "מה חשוב לך לדעת" (focus) asks about, found in the
         *  messages (Watch), notified when there is some; nothing else. */
        ALERT,
    }
}

/** Profiles, by the person's name (as in Settings.autoContacts). */
object Profiles {
    private fun prefs(context: Context) = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    /** Everyone's shows everything: a group's choice of what to show went (UX review round 3, 27.10.2026:
     *  E9b), and a contact's too (the user, 28.10.2026: no "רק מה שביקשתי לדעת" anywhere — everything,
     *  as for a group). One chosen before is read as "הכול". */
    fun load(context: Context, name: String): ContactProfile =
        (prefs(context).getString(name, null)?.let { parse(it) } ?: ContactProfile())
            .let { if (it.show != ContactProfile.Show.ALL) it.copy(show = ContactProfile.Show.ALL) else it }

    /**
     * What to show is what was chosen. Until 17.10.2026, words in "מה חשוב
     * לך לדעת" asking to be told ("רק התראה על שיח אלים") chose an alert by
     * themselves, unseen; the user couldn't tell why a chat went quiet. A
     * profile saved then (no "chosen") keeps what its words chose.
     */
    internal fun parse(s: String): ContactProfile? = runCatching {
        JSONObject(s).let { o ->
            val focus = o.optString("focus")
            val show = runCatching { ContactProfile.Show.valueOf(o.optString("show")) }.getOrDefault(ContactProfile.Show.ALL)
            ContactProfile(
                o.optString("about"), focus, o.optString("remind"), o.optString("relationship"),
                if (!o.optBoolean("chosen") && show == ContactProfile.Show.ALL && focus.isNotBlank() && Watch.asksForAlert(focus)) ContactProfile.Show.ALERT else show,
                o.optBoolean("shopping"),
                (o.optJSONArray("family") ?: org.json.JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) } },
                if (o.has("calendar")) o.optLong("calendar") else null,
                o.optString("email"),
                (o.optJSONArray("nicknames") ?: org.json.JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) } },
                o.optBoolean("noTasks"),
                o.optBoolean("noTopicAlerts"),
                (o.optJSONArray("topics") ?: org.json.JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) } },
            )
        }
    }.getOrNull()

    internal fun json(p: ContactProfile): String =
        JSONObject().put("about", p.about.trim()).put("focus", p.focus.trim()).put("remind", p.remind.trim())
            .put("relationship", p.relationship.trim()).put("show", p.show.name).put("chosen", true).put("shopping", p.shopping)
            .put("family", org.json.JSONArray(p.family)).put("email", p.email.trim())
            .apply { if (p.nicknames.isNotEmpty()) put("nicknames", org.json.JSONArray(p.nicknames)); p.calendar?.let { put("calendar", it) } }
            .apply {
                if (p.noTasks) put("noTasks", true)
                if (p.noTopicAlerts) put("noTopicAlerts", true)
                if (p.topics.isNotEmpty()) put("topics", org.json.JSONArray(p.topics))
            }.toString()

    fun save(context: Context, name: String, p: ContactProfile) {
        val e = prefs(context).edit()
        if (p.isEmpty && p.relationship.isBlank()) e.remove(name)
        else e.putString(name, json(p))
        e.apply()
    }

    fun delete(context: Context, name: String) = prefs(context).edit().remove(name).apply()
}
