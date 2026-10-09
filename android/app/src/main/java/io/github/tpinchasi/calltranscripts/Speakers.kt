package io.github.tpinchasi.calltranscripts

// Labels whisper segments with diarization speakers. A direct port of
// assign_speakers() in the desktop app's diarize.py — see the comments
// there for why it works this way (whisper.cpp word timings can be ~1s
// off, so pieces are labelled by their whole span, and segments are only
// split at whisper's "-" markers or sustained runs of another speaker).

data class Turn(val start: Double, val end: Double, val speaker: Int)

/** A whisper segment before speaker assignment; `words` holds (start, end)
 *  per space-separated word of `text`. */
data class RawSegment(val start: Double, val end: Double, val text: String, val words: List<DoubleArray>)

private const val MIN_RUN_WORDS = 3
private const val MIN_RUN_SECONDS = 1.5

private fun speakerAt(turns: List<Turn>, start: Double, end: Double): Int =
    turns.maxBy { minOf(end, it.end) - maxOf(start, it.start) }.speaker

private fun runs(labels: List<Int>, times: List<DoubleArray>): List<IntArray> {
    val runs = mutableListOf<IntArray>()
    var i = 0
    while (i < labels.size) {
        var j = i
        while (j < labels.size && labels[j] == labels[i]) j++
        runs += intArrayOf(i, j)
        i = j
    }
    fun short(r: IntArray) =
        r[1] - r[0] < MIN_RUN_WORDS || times[r[1] - 1][1] - times[r[0]][0] < MIN_RUN_SECONDS
    while (runs.size > 1) {
        val k = runs.indexOfFirst(::short)
        if (k < 0) break
        if (k > 0) runs[k - 1][1] = runs[k][1] else runs[1][0] = runs[0][0]
        runs.removeAt(k)
    }
    return runs
}

private fun splitSegment(seg: RawSegment, turns: List<Turn>): List<Segment> {
    val words = seg.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val times = seg.words
    if (words.isEmpty() || words.size != times.size) {
        return listOf(Segment(seg.start, seg.end, seg.text, speakerAt(turns, seg.start, seg.end)))
    }
    val pieces = mutableListOf<IntArray>()
    var i = 0
    val cuts = words.indices.filter { words[it] == "-" } + words.size
    for (j in cuts) {
        if (j > i) {
            val labels = (i until j).map { speakerAt(turns, times[it][0], times[it][1]) }
            runs(labels, times.subList(i, j)).forEach { pieces += intArrayOf(i + it[0], i + it[1]) }
        }
        i = j + 1
    }
    val out = mutableListOf<Segment>()
    for ((a, b) in pieces.map { it[0] to it[1] }) {
        val start = if (a == 0) seg.start else times[a][0]
        val end = if (b == words.size) seg.end else times[b - 1][1]
        val speaker = speakerAt(turns, start, end)
        val text = words.subList(a, b).joinToString(" ")
        val last = out.lastOrNull()
        if (last != null && last.speaker == speaker) {
            out[out.size - 1] = last.copy(end = end, text = last.text + " " + text)
        } else {
            out += Segment(start, end, text, speaker)
        }
    }
    return out
}

/** Returns segments with speakers numbered 0, 1, ... by first appearance,
 *  and the number of speakers. */
fun assignSpeakers(segments: List<RawSegment>, turns: List<Turn>): Pair<List<Segment>, Int> {
    val out = segments.flatMap { seg ->
        val near = turns.filter { it.start <= seg.end + 10 && it.end >= seg.start - 10 }.ifEmpty { turns }
        splitSegment(seg, near)
    }
    val order = mutableMapOf<Int, Int>()
    return out.map { it.copy(speaker = order.getOrPut(it.speaker!!) { order.size }) } to order.size
}
