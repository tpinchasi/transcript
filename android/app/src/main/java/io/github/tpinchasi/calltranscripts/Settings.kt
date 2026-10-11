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
    /** Contacts whose calls are always transcribed automatically (even with
     *  autoTranscribe off): contact (Recording.contact) → since when (epoch
     *  seconds; only calls from then on). */
    val autoContacts: Map<String, Long> = emptyMap(),
) {
    /** Whether anything is transcribed automatically. */
    val anyAuto: Boolean get() = autoTranscribe || autoContacts.isNotEmpty()

    /** Whether a new recording should be transcribed automatically. */
    fun autoFor(r: Recording): Boolean =
        (autoTranscribe && r.addedSec >= autoSinceSec) ||
            r.contact?.let { c -> autoContacts[c]?.let { r.addedSec >= it } } == true

    /** Whether calls with this contact are to be transcribed during the call
     *  (the recording's time isn't known yet). */
    fun autoForContact(contact: String?): Boolean = autoTranscribe || (contact != null && contact in autoContacts)

    fun withContact(contact: String, on: Boolean): Settings =
        copy(autoContacts = if (on) autoContacts + (contact to System.currentTimeMillis() / 1000) else autoContacts - contact)

    companion object {
        private const val PREFS = "settings"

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
                .apply()
        }
    }
}
