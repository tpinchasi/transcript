package io.github.tpinchasi.perfectspouse

import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * The text of Word, Excel and PowerPoint files (docx, xlsx, pptx), and of
 * text and CSV files: read on the phone, without a model — the Office
 * formats are zipped XML. Pictures and PDFs are the vision part's
 * (ImageReader).
 *
 * Tables come out a row per line, cells between " | ", so a row of a sheet
 * of turns ("20.10.2026 | ג׳ | נועה") stays together; Excel's dates (numbers
 * with a date format) as "20.10.2026", which Chats.annotateDates knows.
 * Word 97–2003's and Excel's old binary files (doc, xls, ppt) aren't read.
 * (18.10.2026)
 */
object Documents {
    /** Read here; the rest of what's sent is pictures and PDFs (ImageReader), or not read. */
    val EXTENSIONS = setOf("docx", "xlsx", "pptx", "txt", "csv")

    /** What's kept of one: a sheet's rows that name the family are found in it (condense). */
    const val MAX_CHARS = 30_000
    /** An entry of the zip is read up to this much: a document is far smaller. */
    private const val MAX_ENTRY_BYTES = 50L * 1024 * 1024

    fun canRead(fileName: String): Boolean = extension(fileName) in EXTENSIONS

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    /** `f`'s text (`name` says what it is, if `f`'s own name doesn't). Throws if it can't be read. */
    fun read(f: File, name: String = f.name): String {
        val text = when (extension(name)) {
            "docx" -> ZipFile(f).use { z -> Text().collect { docx(z, it) } }
            "xlsx" -> ZipFile(f).use { z -> Text().collect { xlsx(z, it) } }
            "pptx" -> ZipFile(f).use { z -> Text().collect { pptx(z, it) } }
            "csv" -> csv(decode(f.readBytes()))
            "txt" -> decode(f.readBytes())
            else -> error("not a document read here: $name")
        }
        return text.lines().map { it.trimEnd() }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim().take(MAX_CHARS)
    }

    /** UTF-8, or, if it isn't, windows-1255 (Hebrew text files from Windows). */
    internal fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (e: CharacterCodingException) {
        String(bytes, Charset.forName("windows-1255"))
    }

    // ---- Word ----

    private fun docx(zip: ZipFile, out: Text) {
        parse(zip, "word/document.xml", object : Handler() {
            /** Open tables: each one's row being read, and its cell. */
            val rows = ArrayDeque<MutableList<String>>()
            val cell = ArrayDeque<StringBuilder>()
            val paragraph = StringBuilder()
            override fun start(name: String, a: Attributes) {
                when (name) {
                    "tbl" -> rows.addLast(mutableListOf())
                    "tr" -> rows.lastOrNull()?.clear()
                    "tc" -> cell.addLast(StringBuilder())
                    "tab" -> paragraph.append(' ')
                    "br", "cr" -> paragraph.append(if (cell.isEmpty()) "\n" else " ")
                }
            }
            override fun end(name: String, text: String) {
                when (name) {
                    "t" -> paragraph.append(text)
                    "p" -> {
                        val p = paragraph.toString().trim()
                        paragraph.clear()
                        val c = cell.lastOrNull()
                        if (c != null) { if (p.isNotEmpty()) c.append(if (c.isEmpty()) "" else " ").append(p) }
                        else out.line(p)
                    }
                    "tc" -> cell.removeLastOrNull()?.let { rows.lastOrNull()?.add(it.toString().trim()) }
                    "tr" -> rows.lastOrNull()?.let { r ->
                        val line = row(r)
                        // A table in a cell: its rows go into the cell it's in.
                        val outer = cell.lastOrNull()
                        if (outer != null) { if (line.isNotEmpty()) outer.append(if (outer.isEmpty()) "" else " ").append(line) }
                        else out.line(line)
                    }
                    "tbl" -> rows.removeLastOrNull()
                }
            }
        })
    }

    // ---- Excel ----

    private fun xlsx(zip: ZipFile, out: Text) {
        val tabs = tabs(zip)
        for (grid in grids(zip, tabs)) {
            if (grid.rows.isEmpty()) continue
            if (tabs.size > 1 || grid.title.isNotBlank()) out.line("גיליון: ${grid.title}")
            grid.rows.values.forEach { cells -> out.line(row((0..cells.lastKey()).map { cells[it].orEmpty() })) }
            out.line("")
        }
    }

    /**
     * A tab of a sheet, cell by cell: its rows by their number in the sheet
     * (from 1), each one's cells by column (from 0), only those with
     * something in them; and its merged cells, as (rows, columns). For
     * writing into one (SignUps): where it is, and that it's empty.
     */
    class Grid(val title: String, val rows: java.util.SortedMap<Int, java.util.SortedMap<Int, String>>, val merged: List<Pair<IntRange, IntRange>>) {
        fun isMerged(row: Int, column: Int) = merged.any { (r, c) -> row in r && column in c }
    }

    /** An Excel file's tabs that aren't hidden, cell by cell. Throws if it can't be read. */
    fun grids(f: File): List<Grid> = ZipFile(f).use { zip -> grids(zip, tabs(zip)) }

    private fun grids(zip: ZipFile, tabs: List<Pair<String, String>>): List<Grid> {
        val strings = sharedStrings(zip)
        val formats = numberFormats(zip)
        val out = mutableListOf<Grid>()
        var chars = 0
        for ((title, path) in tabs) {
            if (chars > MAX_CHARS) break
            val grid = sheet(zip, path, title, strings, formats)
            chars += grid.rows.values.sumOf { r -> r.values.sumOf { it.length + 3 } }
            out += grid
        }
        return out
    }

    /** The tabs that aren't hidden: (name, path in the zip). */
    private fun tabs(zip: ZipFile): List<Pair<String, String>> {
        val targets = mutableMapOf<String, String>()
        parse(zip, "xl/_rels/workbook.xml.rels", object : Handler() {
            override fun start(name: String, a: Attributes) {
                if (name == "Relationship") targets[a.value("Id") ?: return] = a.value("Target") ?: return
            }
        })
        val sheets = mutableListOf<Pair<String, String>>()
        parse(zip, "xl/workbook.xml", object : Handler() {
            override fun start(name: String, a: Attributes) {
                if (name != "sheet" || a.value("state") == "hidden" || a.value("state") == "veryHidden") return
                val target = targets[a.value("r:id") ?: a.value("id") ?: return] ?: return
                sheets += (a.value("name") ?: "") to (if (target.startsWith("/")) target.drop(1) else "xl/$target")
            }
        })
        return sheets
    }

    private fun sharedStrings(zip: ZipFile): List<String> {
        val all = mutableListOf<String>()
        parse(zip, "xl/sharedStrings.xml", object : Handler() {
            val s = StringBuilder()
            /** Inside a phonetic reading (rPh): not the text. */
            var phonetic = false
            override fun start(name: String, a: Attributes) {
                if (name == "si") s.clear()
                if (name == "rPh") phonetic = true
            }
            override fun end(name: String, text: String) {
                when (name) {
                    "t" -> if (!phonetic) s.append(text)
                    "rPh" -> phonetic = false
                    "si" -> all += s.toString()
                }
            }
        }, required = false)
        return all
    }

    /** What a cell's number is shown as. */
    internal enum class Shown { NUMBER, DATE, TIME, DATE_TIME, PERCENT }

    /** Each cell style's (cellXfs, by index) kind of number. */
    private fun numberFormats(zip: ZipFile): List<Shown> {
        val custom = mutableMapOf<Int, String>()
        val styles = mutableListOf<Shown>()
        parse(zip, "xl/styles.xml", object : Handler() {
            var inCellXfs = false
            override fun start(name: String, a: Attributes) {
                when (name) {
                    "numFmt" -> a.value("numFmtId")?.toIntOrNull()?.let { custom[it] = a.value("formatCode").orEmpty() }
                    "cellXfs" -> inCellXfs = true
                    "xf" -> if (inCellXfs) styles += shown(a.value("numFmtId")?.toIntOrNull() ?: 0, custom)
                }
            }
            override fun end(name: String, text: String) {
                if (name == "cellXfs") inCellXfs = false
            }
        }, required = false)
        return styles
    }

    private fun shown(id: Int, custom: Map<Int, String>): Shown {
        custom[id]?.let { return shown(it) }
        return when (id) {
            9, 10 -> Shown.PERCENT
            14, 15, 16, 17, in 27..31, in 34..36, in 50..58 -> Shown.DATE
            18, 19, 20, 21, 32, 33, 45, 46, 47 -> Shown.TIME
            22 -> Shown.DATE_TIME
            else -> Shown.NUMBER
        }
    }

    /** A custom number format's kind: its quoted text, escapes and colours left out ("[h]" counts). */
    internal fun shown(code: String): Shown {
        val bare = code.substringBefore(';')
            .replace(Regex("\"[^\"]*\""), "").replace(Regex("\\\\."), "")
            .replace(Regex("\\[(?![hms]+])[^]]*]"), "").lowercase()
        val date = bare.any { it == 'd' || it == 'y' }
        val time = bare.any { it == 'h' || it == 's' }
        return when {
            date && time -> Shown.DATE_TIME
            date -> Shown.DATE
            time -> Shown.TIME
            // "mmm" alone: a month's name, a date.
            bare.contains('m') && !bare.contains('0') && !bare.contains('#') -> Shown.DATE
            bare.contains('%') -> Shown.PERCENT
            else -> Shown.NUMBER
        }
    }

    /** A tab's cells (as Grid), up to about MAX_CHARS of them. */
    private fun sheet(zip: ZipFile, path: String, title: String, strings: List<String>, formats: List<Shown>): Grid {
        val rows = sortedMapOf<Int, java.util.SortedMap<Int, String>>()
        val merged = mutableListOf<Pair<IntRange, IntRange>>()
        var chars = 0
        parse(zip, path, object : Handler() {
            var cells = sortedMapOf<Int, String>()
            var number = 0
            var column = 0
            var type = ""
            var style = 0
            val inline = StringBuilder()
            var value: String? = null
            override fun start(name: String, a: Attributes) {
                when (name) {
                    "row" -> { cells = sortedMapOf(); column = 0; number = a.value("r")?.toIntOrNull() ?: (number + 1) }
                    "mergeCell" -> a.value("ref")?.let(::rangeOf)?.let { merged += it }
                    "c" -> {
                        column = a.value("r")?.let(::columnOf) ?: column
                        type = a.value("t").orEmpty()
                        style = a.value("s")?.toIntOrNull() ?: 0
                        inline.clear()
                        value = null
                    }
                }
            }
            override fun end(name: String, text: String) {
                when (name) {
                    "v" -> value = text
                    "t" -> inline.append(text)  // an inline string's
                    "c" -> {
                        val shown = when (type) {
                            "s" -> value?.toIntOrNull()?.let { strings.getOrNull(it) }
                            "inlineStr" -> inline.toString()
                            "b" -> if (value == "1") "TRUE" else "FALSE"
                            "str", "e" -> value
                            else -> value?.toDoubleOrNull()?.let { number(it, formats.getOrElse(style) { Shown.NUMBER }) } ?: value
                        }
                        shown?.trim()?.replace(Regex("\\s*\n\\s*"), " ")?.takeIf { it.isNotEmpty() }?.let { cells[column] = it }
                        column++
                    }
                    "row" -> if (cells.isNotEmpty()) {
                        rows[number] = cells
                        chars += cells.values.sumOf { it.length + 3 }
                        if (chars > MAX_CHARS) throw Enough()
                    }
                }
            }
        })
        return Grid(title, rows, merged)
    }

    /** "C9:D10" → (9..10, 2..3). */
    private fun rangeOf(ref: String): Pair<IntRange, IntRange>? {
        val (a, b) = ref.split(':').let { it.first() to it.last() }
        fun rowOf(r: String) = r.dropWhile { it.isLetter() }.toIntOrNull()
        val r1 = rowOf(a) ?: return null
        val r2 = rowOf(b) ?: return null
        val c1 = columnOf(a) ?: return null
        val c2 = columnOf(b) ?: return null
        return (r1..r2) to (c1..c2)
    }

    /** "C12" → 2. */
    private fun columnOf(ref: String): Int? {
        val letters = ref.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return null
        return letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1
    }

    /** A number as the sheet shows it, near enough: dates as "20.10.2026", times as "08:30". */
    internal fun number(v: Double, shown: Shown): String {
        fun date() = LocalDate.of(1899, 12, 30).plusDays(floor(v).toLong()).let { "${it.dayOfMonth}.${it.monthValue}.${it.year}" }
        fun time() = LocalTime.ofSecondOfDay(((v - floor(v)) * 86400).roundToLong().coerceIn(0, 86399)).let { "%02d:%02d".format(it.hour, it.minute) }
        return when (shown) {
            Shown.DATE -> date()
            Shown.TIME -> time()
            Shown.DATE_TIME -> date() + " " + time()
            Shown.PERCENT -> plain(v * 100) + "%"
            Shown.NUMBER -> plain(v)
        }
    }

    private fun plain(v: Double): String =
        if (v == floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString()
        else "%.4f".format(java.util.Locale.ROOT, v).trimEnd('0').trimEnd('.')

    // ---- PowerPoint ----

    private fun pptx(zip: ZipFile, out: Text) {
        val slides = zip.entries().asSequence().map { it.name }
            .mapNotNull { n -> Regex("""ppt/slides/slide(\d+)\.xml""").matchEntire(n)?.let { it.groupValues[1].toInt() to n } }
            .sortedBy { it.first }.toList()
        for ((i, path) in slides) {
            val lines = mutableListOf<String>()
            parse(zip, path, object : Handler() {
                val p = StringBuilder()
                override fun start(name: String, a: Attributes) {
                    if (name == "br") p.append(' ')
                }
                override fun end(name: String, text: String) {
                    when (name) {
                        "t" -> p.append(text)
                        "p" -> { p.toString().trim().takeIf { it.isNotEmpty() }?.let { lines += it }; p.clear() }
                    }
                }
            })
            if (lines.isNotEmpty()) out.line("שקופית $i: " + lines.joinToString(" / "))
        }
    }

    // ---- CSV ----

    /** Rows as "a | b | c": commas (or semicolons, Excel's in some countries) between quoted or bare cells. */
    internal fun csv(text: String): String {
        val first = text.lineSequence().firstOrNull().orEmpty()
        val sep = if (first.count { it == ';' } > first.count { it == ',' }) ';' else ','
        val rows = mutableListOf<String>()
        var cells = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endRow() {
            cells += cell.toString().trim(); cell.clear()
            while (cells.isNotEmpty() && cells.last().isEmpty()) cells.removeAt(cells.size - 1)
            if (cells.isNotEmpty()) rows += row(cells)
            cells = mutableListOf()
        }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                quoted -> cell.append(if (c == '\n' || c == '\r') ' ' else c)
                c == sep -> { cells += cell.toString().trim(); cell.clear() }
                c == '\n' -> endRow()
                c == '\r' -> {}
                else -> cell.append(c)
            }
            i++
        }
        endRow()
        return rows.joinToString("\n")
    }

    private fun row(cells: List<String>): String = cells.dropLastWhile { it.isEmpty() }.joinToString(" | ")

    // ---- Fitting it in a summary ----

    /**
     * `text` in at most about `budget` characters, for a summary: whole if
     * it fits. Otherwise, first its lines that name any of `names` (the
     * user, their family: a sheet's rows with their child's turns), with the
     * first line of each sheet (its headings) and the document's title line;
     * then as much of the beginning as fits. "…" where lines are left out.
     */
    fun condense(text: String, names: List<String>, budget: Int): String {
        if (text.length <= budget) return text
        val lines = text.lines()
        val keep = sortedSetOf<Int>()
        var used = 0
        fun take(i: Int): Boolean {
            if (i !in lines.indices || i in keep) return true
            if (used + lines[i].length + 1 > budget) return false
            keep += i
            used += lines[i].length + 1
            return true
        }
        take(0)
        lines.indices.filter { lines[it].startsWith("גיליון: ") }.forEach { take(it); take(it + 1) }
        val wanted = names.map { it.trim() }.filter { it.length >= 2 }.distinct()
        for (i in lines.indices) if (wanted.any { Family.named(lines[i], it) }) if (!take(i)) break
        for (i in lines.indices) if (!take(i)) break
        val out = StringBuilder()
        var last = -1
        for (i in keep) {
            if (i > last + 1) out.append("…\n")
            out.append(lines[i]).append('\n')
            last = i
        }
        if (last < lines.size - 1) out.append("…")
        return out.toString().trim()
    }

    /** Of a sheet, what goes into a summary (sheetPart): `lines` of its `total` rows; `named`: the rows naming the family. */
    class SheetPart(val lines: List<String>, val total: Int, val named: Boolean)

    /** At most this many rows of a sheet go into a summary. */
    private const val MAX_NAMED_ROWS = 30

    /**
     * Of a sheet (as read here: "גיליון: <tab>", then its rows), the rows that
     * name any of `names` — the user, their family: their turns in a sheet of
     * turns — each under its tab's name and first row (its headings); if none
     * does, only those. Not all of it: given a month of turns whole, Gemma
     * made each row an event (22 of them) and gave the user a turn that
     * wasn't theirs; given the first 10 rows, said to be others', it made
     * those 10 events (llama.cpp, 18.10.2026).
     */
    fun sheetPart(text: String, names: List<String>): SheetPart {
        class Row(val tab: String?, val headings: String?, val line: String)
        val rows = mutableListOf<Row>()
        var tab: String? = null
        var headings: String? = null
        for (l in text.lines()) {
            if (l.isBlank()) continue
            if (l.startsWith("גיליון: ")) { tab = l; headings = null; continue }
            if (headings == null) { headings = l; continue }
            rows += Row(tab, headings, l)
        }
        if (rows.isEmpty()) return SheetPart(text.lines().filter { it.isNotBlank() }, 0, false)
        val wanted = names.map { it.trim() }.filter { it.length >= 2 }.distinct()
        val named = rows.filter { r -> wanted.any { Family.named(r.line, it) } }.take(MAX_NAMED_ROWS)
        val out = mutableListOf<String>()
        var lastTab: String? = null
        var lastHeadings: String? = null
        // None named: each tab's name and headings, to say what it is.
        for (r in named.ifEmpty { rows.distinctBy { it.tab to it.headings } }) {
            if (r.tab != lastTab) { r.tab?.let { out += it }; lastTab = r.tab; lastHeadings = null }
            if (r.headings != lastHeadings) { r.headings?.let { out += it }; lastHeadings = r.headings }
            if (named.isNotEmpty()) out += r.line
        }
        return SheetPart(out, rows.size, named.isNotEmpty())
    }

    // ---- Reading the XML ----

    /** The text, a line at a time, up to MAX_CHARS (then reading stops). */
    private class Text {
        private val sb = StringBuilder()
        fun line(s: String) {
            if (sb.length > MAX_CHARS) throw Enough()
            sb.append(s).append('\n')
        }
        /** What `read` adds, until it's done or there's enough. */
        fun collect(read: (Text) -> Unit): String {
            try {
                read(this)
            } catch (e: Enough) {
                // As much as is kept.
            }
            return sb.toString()
        }
    }

    private class Enough : RuntimeException()

    /** Elements by their name without its prefix ("w:t" → "t"); `text`: what's directly in one. */
    private abstract class Handler : DefaultHandler() {
        private val chars = StringBuilder()
        open fun start(name: String, a: Attributes) {}
        open fun end(name: String, text: String) {}
        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            chars.clear()
            start(local(qName, localName), attributes)
        }
        override fun endElement(uri: String?, localName: String?, qName: String?) {
            end(local(qName, localName), chars.toString())
            chars.clear()
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            chars.append(ch, start, length)
        }
        private fun local(qName: String?, localName: String?) = (qName?.takeIf { it.isNotEmpty() } ?: localName.orEmpty()).substringAfterLast(':')
    }

    /** An attribute by its name as written ("r:id"), or without its prefix. */
    private fun Attributes.value(name: String): String? =
        getValue(name) ?: (0 until length).firstOrNull { getQName(it).substringAfterLast(':') == name }?.let { getValue(it) }

    /** Parses `path` in `zip`; one that isn't there is an empty document, or, `required`, an error. */
    private fun parse(zip: ZipFile, path: String, handler: Handler, required: Boolean = true) {
        val entry = zip.getEntry(path) ?: if (required) error("$path isn't in the file") else return
        val reader = SAXParserFactory.newInstance().newSAXParser().xmlReader
        // Nothing outside the file is fetched or read.
        runCatching { reader.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        reader.entityResolver = EntityResolver { _, _ -> InputSource(StringReader("")) }
        reader.contentHandler = handler
        try {
            limited(zip.getInputStream(entry)).use { reader.parse(InputSource(it)) }
        } catch (e: Enough) {
            // As much as is kept.
        }
    }

    private fun limited(input: InputStream): InputStream = object : FilterInputStream(input) {
        var read = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it.toLong()) }
        private fun count(n: Long) {
            read += n
            if (read > MAX_ENTRY_BYTES) throw Enough()
        }
    }
}
