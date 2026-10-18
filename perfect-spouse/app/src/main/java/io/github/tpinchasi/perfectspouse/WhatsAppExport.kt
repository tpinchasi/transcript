package io.github.tpinchasi.perfectspouse

import java.time.LocalDateTime

/**
 * A chat exported from WhatsApp (⋮ → More → Export chat), shared into the
 * app: the only way to its messages from before they could be seen in
 * notifications. The export is a text file, "<date>, <time> - <sender>:
 * <text>" a line (alone or in a .zip with the chat's media), its date and
 * time written the phone's way: "13/10/2026, 14:05", "10/13/26, 2:05 PM",
 * "13.10.2026, 14:05", or iPhone's "[13/10/2026, 14:05:33]". A message may
 * go on over several lines. Attachments are named in the text
 * ("PTT-20261013-WA0001.opus (file attached)") and are files next to it.
 */
object WhatsAppExport {
    data class Line(
        val time: LocalDateTime,
        /** Null: a line from WhatsApp itself ("Messages and calls are end-to-end encrypted"). */
        val sender: String?,
        val text: String,
        /** The attached file's name, if the message is one. */
        val attachment: String? = null,
    )

    private const val MARKS = "‎‏‪‫‬‭‮⁦⁧⁨⁩﻿"

    /** "13/10/2026, 14:05 - ", "[13.10.26, 2:05:33 PM] ", "10/13/26 2:05 PM - ". */
    private val START = Regex(
        """^\[?(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{2,4}),?\s+(\d{1,2})[:.](\d{2})(?:[:.](\d{2}))?""" +
            """(?:[\s  ]*([AaPp])\.?\s?[Mm]\.?|[\s  ]*(לפנה["״]צ|אחה["״]צ))?\]?\s*(?:-\s+)?(.*)$""",
    )

    /** "PTT-20261013-WA0001.opus (file attached)", "‎IMG-….jpg (קובץ מצורף)", "<attached: 00000012-PHOTO-….jpg>". */
    private val ATTACHED = Regex(
        """^(?:<attached:\s*([^>]+)>|([\w\-. ]+?\.[A-Za-z0-9]{2,5})\s*\((?:file attached|קובץ מצורף|הקובץ מצורף|[^)]{1,30})\))""",
        RegexOption.IGNORE_CASE,
    )

    /** The chat's name, from the export's file name or the share's subject:
     *  "WhatsApp Chat with דנה.txt", "WhatsApp Chat - דנה.zip",
     *  "צ'אט WhatsApp עם דנה". */
    fun chatName(label: String?): String? {
        val s = label?.filterNot { it in MARKS }?.trim()?.replace(Regex("""\.(txt|zip)$""", RegexOption.IGNORE_CASE), "") ?: return null
        val patterns = listOf(
            Regex("""(?i)whatsapp\s+chat\s+(?:with|-)\s+(.+)"""),
            Regex("""(?i)צ['׳]?אט\s+(?:ב-?)?whatsapp\s+(?:עם|-)\s+(.+)"""),
            Regex("""(?i)שיחת\s+whatsapp\s+(?:עם|-)\s+(.+)"""),
            Regex("""(?i)whatsapp\s+-\s+(.+)"""),
        )
        return patterns.firstNotNullOfOrNull { it.find(s)?.groupValues?.get(1)?.trim()?.takeIf { n -> n.isNotEmpty() } }
    }

    /** The export's messages, oldest first. Whether dates are day-first is
     *  worked out from the dates themselves (one with a 13+ tells), and taken
     *  to be, as in Israel, if none tells. */
    fun parse(text: String): List<Line> {
        val raw = mutableListOf<Pair<List<String>, StringBuilder>>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.filterNot { it in MARKS }
            val m = START.find(line)
            if (m != null) raw += m.groupValues to StringBuilder(m.groupValues[9])
            else if (raw.isNotEmpty()) raw.last().second.append('\n').append(line)
        }
        if (raw.isEmpty()) return emptyList()
        val firsts = raw.map { it.first[1].toInt() }
        val seconds = raw.map { it.first[2].toInt() }
        val dayFirst = when {
            firsts.any { it > 12 } -> true
            seconds.any { it > 12 } -> false
            else -> true
        }
        return raw.mapNotNull { (g, body) ->
            val a = g[1].toInt()
            val b = g[2].toInt()
            val year = g[3].toInt().let { if (it < 100) 2000 + it else it }
            var hour = g[4].toInt()
            val pm = g[7].equals("p", ignoreCase = true) || g[8].startsWith("אחה")
            val am = g[7].equals("a", ignoreCase = true) || g[8].startsWith("לפנה")
            if (pm && hour < 12) hour += 12
            if (am && hour == 12) hour = 0
            val time = runCatching {
                LocalDateTime.of(year, if (dayFirst) b else a, if (dayFirst) a else b, hour, g[5].toInt(), g[6].toIntOrNull() ?: 0)
            }.getOrNull() ?: return@mapNotNull null
            val all = body.toString().trimEnd()
            // "<sender>: <text>"; no ": " (or a long "sender"): WhatsApp's own line.
            val colon = all.indexOf(": ")
            val sender = if (colon in 1..60 && '\n' !in all.substring(0, colon)) all.substring(0, colon).trim() else null
            val said = if (sender != null) all.substring(colon + 2) else all
            val att = ATTACHED.find(said.trim())
            val attachment = att?.let { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim() }
            val rest = if (att != null) said.trim().substring(att.range.last + 1).trim() else said.trim()
            Line(time, sender, if (attachment != null) rest else said.trim(), attachment)
        }
    }

    /** What kind of message an attachment makes: "voice", "image", "document", or null (a video, a sticker…: text only). */
    fun kindOf(file: String): String? = when (file.substringAfterLast('.', "").lowercase()) {
        "opus", "ogg", "m4a", "aac", "mp3", "amr" -> "voice"
        "jpg", "jpeg", "png", "webp", "heic" -> "image"
        "pdf", "docx", "xlsx", "pptx" -> "document"
        else -> null
    }
}
