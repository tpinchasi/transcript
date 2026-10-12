package io.github.tpinchasi.calltranscripts

import android.content.Context
import org.json.JSONObject

data class Settings(
    val language: String? = "he",   // null = auto-detect
    val speakers: Int = 2,          // 0 = off, -1 = auto-detect
    val beamSize: Int = 1,          // 1 = greedy (fast), 5 = beam search (desktop default)
    val threads: Int = 0,           // 0 = one per performance core
    val summaries: Boolean = true,  // summarize each call on the phone, if the model is downloaded
    val liveDuringCalls: Boolean = true,  // with autoTranscribe: transcribe while the call is going on
    val model: String? = null,      // file name in Models.dir
    val autoTranscribe: Boolean = false,
    val autoSinceSec: Long = 0,     // only auto-transcribe calls recorded after enabling
    /** The user's contacts, shared by calls and WhatsApp: their calls are
     *  always transcribed automatically (even with autoTranscribe off), and
     *  their WhatsApp messages are saved (WhatsAppListener). Contact (as the
     *  phone's contacts name them: Recording.contact, or the chat's name in
     *  WhatsApp's notifications; a WhatsApp group too) → since when (epoch
     *  seconds; only calls from then on). */
    val autoContacts: Map<String, Long> = emptyMap(),
    /** Summarize a contact's WhatsApp messages once they've been quiet for
     *  5 minutes (ChatSummaryJob). */
    val whatsAppAutoSummary: Boolean = true,
    /** Keep the summary model loaded this long after a summary (SummaryModel). */
    val keepModelMinutes: Int = 5,
    /** Contacts (usually groups) whose WhatsApp notifications are taken away
     *  once their messages are saved: "muted", but still followed. */
    val quietChats: Set<String> = emptySet(),
) {
    /** Whether anything is transcribed automatically. */
    val anyAuto: Boolean get() = autoTranscribe || autoContacts.isNotEmpty()

    /** Whether a new recording should be transcribed automatically. */
    fun autoFor(r: Recording): Boolean =
        (autoTranscribe && r.addedSec >= autoSinceSec) ||
            r.contact?.let { c -> contactFor(c)?.let { r.addedSec >= autoContacts[it]!! } } == true

    /** Whether calls with this contact are to be transcribed during the call
     *  (the recording's time isn't known yet). */
    fun autoForContact(contact: String?): Boolean = autoTranscribe || (contact != null && contactFor(contact) != null)

    /** Which of autoContacts `name` is: the same name, or for someone who
     *  isn't in the phone's contacts, the same number however it's written
     *  (the Phone app's "050-123-4567", WhatsApp's "+972 50-123-4567"). */
    fun contactFor(name: String): String? =
        name.takeIf { it in autoContacts } ?: phoneKey(name)?.let { k -> autoContacts.keys.firstOrNull { phoneKey(it) == k } }

    fun withContact(contact: String, on: Boolean): Settings =
        copy(autoContacts = if (on) autoContacts + (contact to System.currentTimeMillis() / 1000) else autoContacts - contact)

    companion object {
        private const val PREFS = "settings"

        /** A number's last 9 digits (without the country code or leading 0). */
        private fun phoneKey(s: String): String? =
            s.filter { it.isDigit() }.takeIf { d -> d.length >= 7 && s.none { it.isLetter() } }?.takeLast(9)

        fun load(context: Context): Settings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return Settings(
                language = p.getString("language", "he")?.ifEmpty { null },
                speakers = p.getInt("speakers", 2),
                beamSize = p.getInt("beamSize", 1),
                threads = p.getInt("threads", 0),
                summaries = p.getBoolean("summaries", true),
                liveDuringCalls = p.getBoolean("liveDuringCalls", true),
                model = p.getString("model", null),
                autoTranscribe = p.getBoolean("autoTranscribe", false),
                autoSinceSec = p.getLong("autoSinceSec", 0),
                autoContacts = runCatching {
                    JSONObject(p.getString("autoContacts", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } }
                }.getOrDefault(emptyMap()),
                whatsAppAutoSummary = p.getBoolean("whatsAppAutoSummary", true),
                keepModelMinutes = p.getInt("keepModelMinutes", 5),
                quietChats = p.getStringSet("quietChats", emptySet())!!.toSet(),
            )
        }

        fun save(context: Context, s: Settings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("language", s.language ?: "")
                .putInt("speakers", s.speakers)
                .putInt("beamSize", s.beamSize)
                .putInt("threads", s.threads)
                .putBoolean("summaries", s.summaries)
                .putBoolean("liveDuringCalls", s.liveDuringCalls)
                .putString("model", s.model)
                .putBoolean("autoTranscribe", s.autoTranscribe)
                .putLong("autoSinceSec", s.autoSinceSec)
                .putString("autoContacts", JSONObject(s.autoContacts).toString())
                .putBoolean("whatsAppAutoSummary", s.whatsAppAutoSummary)
                .putInt("keepModelMinutes", s.keepModelMinutes)
                .putStringSet("quietChats", s.quietChats)
                .apply()
        }
    }
}
