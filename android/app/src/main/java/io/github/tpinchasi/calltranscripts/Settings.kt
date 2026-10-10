package io.github.tpinchasi.calltranscripts

import android.content.Context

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
) {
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
                .apply()
        }
    }
}
