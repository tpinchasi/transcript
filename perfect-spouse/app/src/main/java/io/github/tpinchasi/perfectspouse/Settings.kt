package io.github.tpinchasi.perfectspouse

import android.content.Context
import org.json.JSONObject

/**
 * What the user chooses: the people they follow, and little else. Everything
 * technical is fixed (see the `val`s below), at what Call Transcripts found
 * works best for Hebrew calls on a phone; none of it is shown in the app.
 */
data class Settings(
    /** The people the user follows: their calls are transcribed and summarized
     *  automatically, and their WhatsApp and SMS messages saved (MessageListener).
     *  Name (as the phone's contacts name them: Recording.contact, or the
     *  chat's name in WhatsApp's notifications; a WhatsApp group too) → since
     *  when (epoch seconds; only calls from then on). */
    val autoContacts: Map<String, Long> = emptyMap(),
    /** The phone numbers of people picked from the contacts, by name: a call
     *  or chat that shows the number instead (someone renamed or deleted
     *  the contact) is still theirs. */
    val phones: Map<String, String> = emptyMap(),
    /** People (usually groups) whose WhatsApp notifications are taken away
     *  once their messages are saved: "muted", but still followed. */
    val quietChats: Set<String> = emptySet(),
    /** First-run setup was gone through (OnboardingScreen). */
    val onboarded: Boolean = false,
    /** The user agreed to download the models over mobile data. */
    val downloadOnMobileData: Boolean = false,
    /** Notify when a summary is ready (reminders always notify). */
    val notifySummaries: Boolean = true,
    /** The user said whether to bring in what was said before setup (CatchUp, on the last setup page). */
    val backfillAsked: Boolean = false,
    /** Appointments and deadlines in services' SMS become reminders (Sms.kt). */
    val smsReminders: Boolean = true,
    /** Appointments, payments and deadlines in emails (Gmail's notifications, Mail.kt) become reminders. */
    val emailReminders: Boolean = true,
    /** Senders the user doesn't want read, by the name shown: services' SMS,
     *  and emails ("AliExpress", from a new address each time). */
    val ignoredSenders: Set<String> = emptySet(),
    /** WhatsApp's messages are read directly, with WhatsApp linked
     *  (WhatsAppLink), rather than from its notifications (MessageListener). */
    val whatsAppDirect: Boolean = false,
    /** Google Docs, Sheets and Slides linked in messages are opened and read,
     *  if anyone with the link may (Links). */
    val openLinks: Boolean = true,
    /** How much of each call is transcribed and summarized, in minutes from
     *  its start; 0, all of it. The rest of one can be asked for later
     *  (CallScreen, CutCalls). Asked for (19.10.2026): long calls are mostly
     *  small talk after the start, and transcribing them heats the phone. */
    val callMinutes: Int = DEFAULT_CALL_MINUTES,
    /** A heads-up this many minutes before an event with a time, besides its
     *  reminder that morning or the evening before; 0, none (asked for,
     *  19.10.2026: "as today + 1 hour before"). */
    val eventLeadMinutes: Int = 60,
    /** A heads-up this many minutes before a task whose time was said, besides
     *  the one at its time; 0, none (asked for, 19.10.2026: 15 by default). */
    val taskLeadMinutes: Int = 15,
    /** Requests said out loud become tasks (ListenService, VoiceRequests): the microphone listens. */
    val listen: Boolean = false,
    /** Listening only between these, in minutes from midnight (-1: always); `listenFrom` > `listenTo`: overnight. */
    val listenFrom: Int = -1,
    val listenTo: Int = -1,
    /** Gemma and Whisper run on the Snapdragon NPU where they can (Npu), under "מתקדם". */
    val npu: Boolean = true,
    /** Beta, under "מתקדם": agents with tools (agents/) for chat summaries and the Assistant —
     *  off, beside today's code to measure them (today's saves), or instead of it (today's as the fallback). */
    val agents: AgentsMode = AgentsMode.OFF,
) {
    /** Whether a service's messages (not followed) are read at all: by SMS or by email. */
    val serviceReminders: Boolean get() = smsReminders || emailReminders

    // Fixed, not settings.
    /** Transcription language: Hebrew (the built-in model is ivrit.ai's). */
    val language: String get() = "he"
    /** Speakers per call: two, a phone call. */
    val speakers: Int get() = 2
    /** Greedy decoding: much faster than beam search, as good on calls. */
    val beamSize: Int get() = 1
    /** Calls and chats are always summarized. */
    val summaries: Boolean get() = true
    /** Calls of people followed are transcribed while they go on. */
    val liveDuringCalls: Boolean get() = true
    val whatsAppAutoSummary: Boolean get() = true

    /** How much of a call to transcribe, in seconds; 0, all of it. */
    val callSeconds: Int get() = callMinutes * 60

    /** Whether anything is transcribed automatically. */
    val anyAuto: Boolean get() = autoContacts.isNotEmpty()

    /** Whether a new recording should be transcribed automatically. */
    fun autoFor(r: Recording): Boolean =
        r.contact?.let { c -> contactFor(c)?.let { r.addedSec >= autoContacts[it]!! } } == true

    /** Whether calls with this contact are to be transcribed during the call
     *  (the recording's time isn't known yet). */
    fun autoForContact(contact: String?): Boolean = contact != null && contactFor(contact) != null

    /** The person a call or chat is with, as followed (or the name itself). */
    fun personFor(name: String): String = contactFor(name) ?: name

    /** Which of autoContacts `name` is: the same name, or for someone who
     *  isn't in the phone's contacts, the same number however it's written
     *  (the Phone app's "050-123-4567", WhatsApp's "+972 50-123-4567"). */
    fun contactFor(name: String): String? =
        name.takeIf { it in autoContacts } ?: phoneKey(name)?.let { k ->
            autoContacts.keys.firstOrNull { phoneKey(it) == k || phones[it]?.let(::phoneKey) == k }
        }

    fun withContact(contact: String, on: Boolean, phone: String? = null): Settings = copy(
        autoContacts = if (on) autoContacts + (contact to (autoContacts[contact] ?: (System.currentTimeMillis() / 1000))) else autoContacts - contact,
        phones = if (on && !phone.isNullOrBlank()) phones + (contact to phone) else if (on) phones else phones - contact,
    )

    companion object {
        private const val PREFS = "settings"
        /**
         * Whether the app notifies at all: "קבלת התראות על משימות ואירועים
         * חדשים" (notifySummaries) on — of each task and event made, and of
         * what needs the user; off, nothing but the reminders set (the
         * designer's, UX review round 3, 27.10.2026: L6). Android's own
         * notice while the app works stays: Android asks for it.
         */
        fun notifies(context: Context): Boolean = load(context).notifySummaries

        const val DEFAULT_CALL_MINUTES = 5
        /** The choices offered (0: the whole call). */
        /** Round 3 (27.10.2026: L12): no "2 הדקות הראשונות"; a 2 saved before still works. */
        val CALL_MINUTES = listOf(5, 10, 15, 30, 0)
        /** Heads-ups offered, in minutes (0: none). */
        val EVENT_LEADS = listOf(0, 15, 30, 60, 120)
        val TASK_LEADS = listOf(0, 5, 10, 15, 30, 60)

        /** A number's last 9 digits (without the country code or leading 0). */
        private fun phoneKey(s: String): String? =
            s.filter { it.isDigit() }.takeIf { d -> d.length >= 7 && s.none { it.isLetter() } }?.takeLast(9)

        fun load(context: Context): Settings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return Settings(
                autoContacts = runCatching {
                    JSONObject(p.getString("autoContacts", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } }
                }.getOrDefault(emptyMap()),
                phones = runCatching {
                    JSONObject(p.getString("phones", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
                }.getOrDefault(emptyMap()),
                quietChats = p.getStringSet("quietChats", emptySet())!!.toSet(),
                onboarded = p.getBoolean("onboarded", false),
                downloadOnMobileData = p.getBoolean("downloadOnMobileData", false),
                notifySummaries = p.getBoolean("notifySummaries", true),
                backfillAsked = p.getBoolean("backfillAsked", false),
                smsReminders = p.getBoolean("smsReminders", true),
                emailReminders = p.getBoolean("emailReminders", true),
                ignoredSenders = p.getStringSet("ignoredSenders", emptySet())!!.toSet(),
                whatsAppDirect = p.getBoolean("whatsAppDirect", false),
                openLinks = p.getBoolean("openLinks", true),
                callMinutes = p.getInt("callMinutes", DEFAULT_CALL_MINUTES),
                eventLeadMinutes = p.getInt("eventLead", 60),
                taskLeadMinutes = p.getInt("taskLead", 15),
                listen = p.getBoolean("listen", false),
                listenFrom = p.getInt("listenFrom", -1),
                listenTo = p.getInt("listenTo", -1),
                npu = p.getBoolean("npu", true),
                agents = runCatching { AgentsMode.valueOf(p.getString("agents", "OFF")!!) }.getOrDefault(AgentsMode.OFF),
            )
        }

        fun save(context: Context, s: Settings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("autoContacts", JSONObject(s.autoContacts).toString())
                .putString("phones", JSONObject(s.phones).toString())
                .putStringSet("quietChats", s.quietChats)
                .putBoolean("onboarded", s.onboarded)
                .putBoolean("downloadOnMobileData", s.downloadOnMobileData)
                .putBoolean("notifySummaries", s.notifySummaries)
                .putBoolean("backfillAsked", s.backfillAsked)
                .putBoolean("smsReminders", s.smsReminders)
                .putBoolean("emailReminders", s.emailReminders)
                .putStringSet("ignoredSenders", s.ignoredSenders)
                .putBoolean("whatsAppDirect", s.whatsAppDirect)
                .putBoolean("openLinks", s.openLinks)
                .putInt("callMinutes", s.callMinutes)
                .putInt("eventLead", s.eventLeadMinutes)
                .putInt("taskLead", s.taskLeadMinutes)
                .putBoolean("listen", s.listen)
                .putInt("listenFrom", s.listenFrom)
                .putInt("listenTo", s.listenTo)
                .putBoolean("npu", s.npu)
                .putString("agents", s.agents.name)
                .apply()
        }

        /** Changes the saved settings (re-read first, so concurrent changes elsewhere aren't lost). */
        fun update(context: Context, change: (Settings) -> Settings): Settings =
            change(load(context)).also { save(context, it) }
    }
}

/** Settings.agents: today's code only; the agents beside it, measured (today's saves); the agents instead (today's if they fail). */
enum class AgentsMode { OFF, MEASURE, ON }
