package io.github.tpinchasi.perfectspouse

import org.json.JSONArray
import org.json.JSONObject

data class Summary(val text: String, val model: String, val ms: Long, val passes: Int)

data class Segment(val start: Double, val end: Double, val text: String, val speaker: Int? = null)

/** How long each stage took — the point of this build is judging whether
 *  on-device transcription is fast enough. */
data class Timings(
    val decodeMs: Long,
    val diarizeMs: Long,
    val transcribeMs: Long,
    val threads: Int,
    val device: String,
    val cpu: String,
    /** Wall-clock total. 0 in transcripts from versions that ran the stages
     *  one after another, where the total is their sum. */
    val totalMs: Long = 0,
    /** Set when the call was transcribed while it was going on: how long
     *  after hang-up the transcript was ready. */
    val afterCallMs: Long = 0,
) {
    val total: Long get() = totalMs.takeIf { it > 0 } ?: (decodeMs + diarizeMs + transcribeMs)
}

/** Same fields as the desktop app's NAME.json, plus timings. */
data class Transcript(
    val language: String?,
    val model: String,
    val duration: Double,
    val speakers: List<String>,
    val warning: String?,
    val segments: List<Segment>,
    val timings: Timings?,
    /** On-device summary (Summarizer), if one was made. */
    val summary: Summary? = null,
    /** Each speaker's voiceprint (MyVoice.kt), by speaker index; null where a
     *  speaker said too little. Null in transcripts made before voiceprints. */
    val voices: List<FloatArray?>? = null,
    /** The whole call's length, in seconds, when only its start (`duration`)
     *  was transcribed (Settings.callMinutes); null when all of it was. */
    val wholeDuration: Double? = null,
) {
    /** Only the call's start was transcribed: the rest can be asked for. */
    val cut: Boolean get() = wholeDuration != null
    fun toJson(): JSONObject = JSONObject().apply {
        put("language", language ?: JSONObject.NULL)
        put("model", model)
        put("duration", duration)
        wholeDuration?.let { put("whole_duration", it) }
        put("speakers", JSONArray(speakers))
        put("warning", warning ?: JSONObject.NULL)
        put("segments", JSONArray().apply {
            segments.forEach { s ->
                put(JSONObject().apply {
                    put("start", s.start)
                    put("end", s.end)
                    put("text", s.text)
                    put("speaker", s.speaker ?: JSONObject.NULL)
                })
            }
        })
        summary?.let { s ->
            put("summary", JSONObject().apply {
                put("text", s.text)
                put("model", s.model)
                put("ms", s.ms)
                put("passes", s.passes)
            })
        }
        voices?.let { v ->
            put("voices", JSONArray().apply {
                v.forEach { e -> put(e?.let { JSONArray().apply { it.forEach { x -> put(x.toDouble()) } } } ?: JSONObject.NULL) }
            })
        }
        timings?.let { t ->
            put("timings", JSONObject().apply {
                put("decode_ms", t.decodeMs)
                put("diarize_ms", t.diarizeMs)
                put("transcribe_ms", t.transcribeMs)
                put("threads", t.threads)
                put("device", t.device)
                put("cpu", t.cpu)
                put("total_ms", t.totalMs)
                put("after_call_ms", t.afterCallMs)
            })
        }
    }

    /** Readable transcript, same format as the desktop .txt. */
    fun toText(): String {
        if (speakers.isEmpty()) return segments.joinToString("\n") { it.text }
        val turns = mutableListOf<String>()
        var prev: Int? = null
        for (s in segments) {
            if (turns.isNotEmpty() && s.speaker == prev) {
                turns[turns.size - 1] += " " + s.text
            } else {
                turns += "[${formatTime(s.start)}] ${speakers[s.speaker!!]}: ${s.text}"
            }
            prev = s.speaker
        }
        return turns.joinToString("\n\n")
    }

    companion object {
        fun fromJson(o: JSONObject): Transcript {
            val segs = o.getJSONArray("segments")
            val spk = o.getJSONArray("speakers")
            return Transcript(
                language = o.optString("language").takeUnless { o.isNull("language") },
                model = o.optString("model"),
                duration = o.optDouble("duration", 0.0),
                wholeDuration = if (o.has("whole_duration")) o.getDouble("whole_duration") else null,
                speakers = List(spk.length()) { spk.getString(it) },
                warning = o.optString("warning").takeUnless { o.isNull("warning") || it.isEmpty() },
                segments = List(segs.length()) {
                    val s = segs.getJSONObject(it)
                    Segment(
                        s.getDouble("start"), s.getDouble("end"), s.getString("text"),
                        if (s.isNull("speaker")) null else s.getInt("speaker"),
                    )
                },
                voices = o.optJSONArray("voices")?.let { v ->
                    List(v.length()) { i ->
                        v.optJSONArray(i)?.let { e -> FloatArray(e.length()) { e.getDouble(it).toFloat() } }
                    }
                },
                summary = o.optJSONObject("summary")?.let { s ->
                    Summary(s.getString("text"), s.optString("model"), s.optLong("ms"), s.optInt("passes", 1))
                },
                timings = o.optJSONObject("timings")?.let { t ->
                    Timings(
                        t.getLong("decode_ms"), t.getLong("diarize_ms"), t.getLong("transcribe_ms"),
                        t.getInt("threads"), t.optString("device"), t.optString("cpu"),
                        t.optLong("total_ms", 0),
                        t.optLong("after_call_ms", 0),
                    )
                },
            )
        }
    }
}

fun formatTime(sec: Double): String {
    val s = sec.toInt().coerceAtLeast(0)
    val h = s / 3600
    val m = s / 60 % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s % 60) else "%02d:%02d".format(m, s % 60)
}
