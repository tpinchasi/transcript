package io.github.tpinchasi.perfectspouse

/** Reading a summary's text (what's left of the model's reply after
 *  Chats.parseTasks takes the reminders, events and details out):
 *  "**בקצרה:** …" and "**עיקרי הדברים:**" with its points. */
object Summaries {
    data class Parsed(val short: String, val points: List<String>)

    private val SHORT = listOf("בקצרה", "In short")
    private val POINTS = listOf("עיקרי הדברים", "Main points", "להמשך", "Next steps")

    private fun label(line: String, names: List<String>): String? {
        val t = line.trim().trimStart('*', '#', ' ')
        val name = names.firstOrNull { t.startsWith(it, ignoreCase = true) } ?: return null
        return t.removePrefix(name).trimStart('*', ':', ' ').trim()
    }

    private fun clean(line: String) =
        line.trim().trimStart('-', '*', '•', ' ').replace(Regex("""^\d+[.)]\s*"""), "").replace("**", "").trim()

    fun parse(text: String): Parsed {
        val lines = text.lines().filter { it.isNotBlank() }
        val shortAt = lines.indexOfFirst { label(it, SHORT) != null }
        val pointsAt = lines.indexOfFirst { label(it, POINTS) != null }
        if (shortAt < 0 && pointsAt < 0) return Parsed(lines.joinToString(" ") { clean(it) }, emptyList())
        val short = if (shortAt < 0) "" else {
            val end = if (pointsAt > shortAt) pointsAt else lines.size
            (listOf(label(lines[shortAt], SHORT)!!) + lines.subList(shortAt + 1, end)).map(::clean).filter { it.isNotEmpty() }.joinToString(" ")
        }
        val points = if (pointsAt < 0) emptyList() else {
            val end = if (shortAt > pointsAt) shortAt else lines.size
            (listOf(label(lines[pointsAt], POINTS)!!) + lines.subList(pointsAt + 1, end)).map(::clean)
                .filter { it.isNotEmpty() && it.lowercase() !in setOf("אין", "none", "אין.", "none.") }
        }
        return Parsed(short, points)
    }

    /** The summary's first sentence, for a notification or a feed card. */
    fun firstSentence(text: String, max: Int = 160): String {
        val p = parse(text)
        val s = p.short.ifEmpty { p.points.firstOrNull().orEmpty() }
        val end = Regex("""[.!?](\s|$)""").find(s)?.range?.first?.plus(1) ?: s.length
        val first = s.substring(0, end).trim()
        return if (first.length <= max) first else first.take(max - 1).trimEnd() + "…"
    }
}
