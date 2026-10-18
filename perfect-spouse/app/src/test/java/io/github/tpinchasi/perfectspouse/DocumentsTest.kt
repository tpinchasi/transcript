package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentsTest {
    private fun zip(name: String, entries: Map<String, String>): File =
        File.createTempFile("doc", name).apply {
            deleteOnExit()
            ZipOutputStream(outputStream()).use { z ->
                entries.forEach { (path, xml) ->
                    z.putNextEntry(ZipEntry(path))
                    z.write(xml.toByteArray())
                    z.closeEntry()
                }
            }
        }

    private val W = """xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main""""

    /** Paragraphs a line each; a table a row per line, its cells between " | ". */
    @Test
    fun word() {
        val f = zip(".docx", mapOf("word/document.xml" to """<?xml version="1.0" encoding="UTF-8"?>
<w:document $W><w:body>
<w:p><w:r><w:t>טיול שנתי</w:t></w:r><w:r><w:t xml:space="preserve"> לכיתה ג׳</w:t></w:r></w:p>
<w:p><w:r><w:t>יש להביא:</w:t></w:r><w:r><w:br/><w:t>כובע ומים</w:t></w:r></w:p>
<w:tbl>
<w:tr><w:tc><w:p><w:r><w:t>תאריך</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>מלווה</w:t></w:r></w:p></w:tc></w:tr>
<w:tr><w:tc><w:p><w:r><w:t>20.10.2026</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>אמא של נועה</w:t></w:r></w:p><w:p><w:r><w:t>ואבא של דני</w:t></w:r></w:p></w:tc></w:tr>
</w:tbl>
<w:p><w:r><w:delText>מחוק</w:delText></w:r></w:p>
</w:body></w:document>"""))
        assertEquals(
            "טיול שנתי לכיתה ג׳\nיש להביא:\nכובע ומים\nתאריך | מלווה\n20.10.2026 | אמא של נועה ואבא של דני",
            Documents.read(f, "a.docx"),
        )
    }

    /** Every tab that isn't hidden, its rows; dates (numbers with a date format) as dates; empty cells kept in a row. */
    @Test
    fun excel() {
        val serial = ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), LocalDate.of(2026, 10, 20))
        val f = zip(".xlsx", mapOf(
            "xl/workbook.xml" to """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<sheets><sheet name="נשק וסע" sheetId="1" r:id="rId4"/><sheet name="ישן" sheetId="2" state="hidden" r:id="rId5"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId4" Type="worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId5" Type="worksheet" Target="/xl/worksheets/sheet2.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<si><t>תאריך</t></si><si><t>שעה</t></si><si><r><t>הורה</t></r><r><t xml:space="preserve"> מלווה</t></r></si><si><t>נועה פינחסי</t><rPh><t>x</t></rPh></si></sst>""",
            "xl/styles.xml" to """<?xml version="1.0"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<numFmts><numFmt numFmtId="164" formatCode="dd/mm/yyyy"/><numFmt numFmtId="165" formatCode="h:mm"/></numFmts>
<cellStyleXfs><xf numFmtId="14"/></cellStyleXfs>
<cellXfs><xf numFmtId="0"/><xf numFmtId="164"/><xf numFmtId="165"/><xf numFmtId="9"/></cellXfs></styleSheet>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c></row>
<row r="2"><c r="A2" s="1"><v>$serial</v></c><c r="B2" s="2"><v>0.3125</v></c><c r="C2" t="s"><v>3</v></c></row>
<row r="3"><c r="A3" s="1"><v>${serial + 1}</v></c><c r="D3" t="inlineStr"><is><t>חסר</t></is></c><c r="E3" s="3"><v>0.5</v></c></row>
<row r="4"><c r="A4" s="0"/></row>
<row r="5"><c r="A5"><v>12.5</v></c><c r="B5" t="b"><v>1</v></c><c r="C5" t="str"><f>A5*2</f><v>25</v></c></row>
</sheetData></worksheet>""",
            "xl/worksheets/sheet2.xml" to """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
<row r="1"><c r="A1" t="inlineStr"><is><t>לא אמור להופיע</t></is></c></row></sheetData></worksheet>""",
        ))
        assertEquals(
            "גיליון: נשק וסע\nתאריך | שעה | הורה מלווה\n20.10.2026 | 07:30 | נועה פינחסי\n21.10.2026 |  |  | חסר | 50%\n12.5 | TRUE | 25",
            Documents.read(f, "a.xlsx"),
        )
    }

    @Test
    fun numberFormats() {
        assertEquals(Documents.Shown.DATE, Documents.shown("d.m.yyyy"))
        assertEquals(Documents.Shown.DATE, Documents.shown("[\$-he-IL]dddd, d mmmm yyyy"))
        assertEquals(Documents.Shown.TIME, Documents.shown("[h]:mm:ss"))
        assertEquals(Documents.Shown.DATE_TIME, Documents.shown("dd/mm/yyyy hh:mm"))
        assertEquals(Documents.Shown.NUMBER, Documents.shown("#,##0.00 \"ש\"\"ח\""))
        assertEquals(Documents.Shown.NUMBER, Documents.shown("[Red]0.00"))
        assertEquals(Documents.Shown.PERCENT, Documents.shown("0.0%"))
        assertEquals("8.5.2026 14:00", Documents.number(46150 + 14 / 24.0, Documents.Shown.DATE_TIME))
    }

    @Test
    fun powerPoint() {
        val a = """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main""""
        val f = zip(".pptx", mapOf(
            "ppt/slides/slide10.xml" to """<?xml version="1.0"?><p:sld $a><a:p><a:r><a:t>סוף</a:t></a:r></a:p></p:sld>""",
            "ppt/slides/slide2.xml" to """<?xml version="1.0"?><p:sld $a><a:p><a:r><a:t>אסיפת הורים</a:t></a:r></a:p><a:p><a:r><a:t>יום ג׳ 19:00</a:t></a:r></a:p></p:sld>""",
            "ppt/slides/slide1.xml" to """<?xml version="1.0"?><p:sld $a><a:p><a:r><a:t>שנה טובה</a:t></a:r></a:p></p:sld>""",
        ))
        assertEquals("שקופית 1: שנה טובה\nשקופית 2: אסיפת הורים / יום ג׳ 19:00\nשקופית 10: סוף", Documents.read(f, "a.pptx"))
    }

    /** Commas or semicolons; quoted cells with commas, quotes and line breaks in them. */
    @Test
    fun csv() {
        assertEquals("תאריך | הורה\n20.10 | נועה, ודני\nאמר \"כן\" | שתי שורות", Documents.csv("תאריך,הורה\r\n20.10,\"נועה, ודני\"\r\n\"אמר \"\"כן\"\"\",\"שתי\nשורות\",,\n"))
        assertEquals("a | b", Documents.csv("a;b"))
    }

    @Test
    fun hebrewTextFromWindows() {
        val bytes = "שלום".toByteArray(charset("windows-1255"))
        assertEquals("שלום", Documents.decode(bytes))
        assertEquals("שלום", Documents.decode("﻿שלום".toByteArray()))
    }

    /** Old binary files aren't read; everything else of the Office formats is. */
    @Test
    fun whatIsRead() {
        assertTrue(Documents.canRead("תורות.XLSX"))
        assertFalse(Documents.canRead("old.doc"))
        assertTrue(Chats.canRead("a.docx") && Chats.canRead("b.pdf") && Chats.canRead("c.heic"))
        assertFalse(Chats.canRead("d.xls"))
    }

    /** A long sheet: its headings and the rows naming the family first, then its beginning, "…" where left out. */
    @Test
    fun condensed() {
        val rows = (1..60).map { d -> "$d.11.2026 | " + if (d == 40) "נועה" else if (d == 52) "אבא של לנועה" else "ילד $d" }
        val text = (listOf("גיליון: נשק וסע", "תאריך | מלווה") + rows).joinToString("\n")
        val out = Documents.condense(text, listOf("נועה"), 200)
        assertTrue(out, out.startsWith("גיליון: נשק וסע\nתאריך | מלווה\n1.11.2026 | ילד 1\n"))
        assertTrue(out, out.contains("…\n40.11.2026 | נועה\n…\n52.11.2026 | אבא של לנועה\n…"))
        assertTrue(out.length <= 210)
        assertEquals("short", Documents.condense("short", listOf("נועה"), 200))
    }
}

class SheetInSummaryTest {
    private val zone = java.time.ZoneId.systemDefault()
    private fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val sheet = "גיליון: נובמבר\nתאריך | הורה מלווה\n9.11.2026 | דני\n10.11.2026 | נועה פינחסי\n11.11.2026 | רון\n24.11.2026 | לנועה"

    /** Only the rows naming the family, under their tab and headings; none: only the headings. */
    @Test
    fun theFamilysRows() {
        val p = Documents.sheetPart(sheet, listOf("נועה"))
        assertEquals(listOf("גיליון: נובמבר", "תאריך | הורה מלווה", "10.11.2026 | נועה פינחסי", "24.11.2026 | לנועה"), p.lines)
        assertEquals(4, p.total)
        assertTrue(p.named)
        val none = Documents.sheetPart(sheet, listOf("אביגיל"))
        assertEquals(listOf("גיליון: נובמבר", "תאריך | הורה מלווה"), none.lines)
        assertFalse(none.named)
    }

    /** A linked sheet in a summary: the message's words without the link, what it is, its rows quoted with their dates. */
    @Test
    fun aLinkedSheet() {
        val url = "https://docs.google.com/spreadsheets/d/1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms/edit?usp=sharing"
        val m = ChatMessage(at("2026-10-18T08:05"), "אורית", "טבלת התורנויות לנובמבר:\n$url", media = MediaNote(Links.KIND, "תורנויות", source = url, text = sheet))
        val chat = Chat("הורי הכיתה", group = true, messages = listOf(m))
        val (_, lines) = Chats.summaryInput(chat, chat.messages, true, names = listOf("נועה"))
        assertEquals(
            listOf(
                "--- יום ראשון 2026-10-18 ---",
                "אורית: טבלת התורנויות לנובמבר: [גיליון ״תורנויות״ מהקישור — רק השורות שמופיעים בהן אני או המשפחה שלי, מתוך 4]",
                "> גיליון: נובמבר",
                "> תאריך | הורה מלווה",
                "> 10.11.2026 [2026-11-10] | נועה פינחסי",
                "> 24.11.2026 [2026-11-24] | לנועה",
            ),
            lines,
        )
        // Not opened: the words, the link marked.
        val failed = m.copy(media = MediaNote(Links.KIND, source = url, error = Links.NOT_FOUND))
        val (_, l2) = Chats.summaryInput(chat.copy(messages = listOf(failed)), listOf(failed), true)
        assertEquals("אורית: טבלת התורנויות לנובמבר: [קישור שלא נפתח]", l2[1])
    }
}

class LinksTest {
    @Test
    fun found() {
        assertEquals(
            "https://docs.google.com/spreadsheets/d/1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms/edit?usp=sharing",
            Links.find("טבלת התורות: https://docs.google.com/spreadsheets/d/1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms/edit?usp=sharing. נא למלא"),
        )
        assertEquals(
            "https://drive.google.com/file/d/1aBcDeFgHiJkLmNoPqRsTuVwXyZ012345/view",
            Links.find("(https://drive.google.com/file/d/1aBcDeFgHiJkLmNoPqRsTuVwXyZ012345/view)"),
        )
        assertNull(Links.find("https://forms.gle/abc and https://example.com/docs.google.com"))
    }

    @Test
    fun exported() {
        val id = "1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms"
        assertEquals("https://docs.google.com/spreadsheets/d/$id/export?format=xlsx", Links.export("https://docs.google.com/spreadsheets/d/$id/edit#gid=0"))
        assertEquals("https://docs.google.com/document/d/$id/export?format=txt", Links.export("https://docs.google.com/document/u/1/d/$id/edit"))
        assertEquals("https://docs.google.com/presentation/d/$id/export/txt", Links.export("https://docs.google.com/presentation/d/$id/"))
        assertEquals("https://docs.google.com/spreadsheets/d/e/$id/pub?output=xlsx", Links.export("https://docs.google.com/spreadsheets/d/e/$id/pubhtml"))
        assertNull(Links.export("https://docs.google.com/document/d/e/$id/pub"))
        assertEquals(
            "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t",
            Links.export("https://drive.google.com/open?usp=x&id=$id"),
        )
        assertEquals(Links.Type.SHEET, Links.type("https://docs.google.com/spreadsheets/d/$id/edit"))
    }

    @Test
    fun named() {
        assertEquals("Example Spreadsheet.xlsx", Links.fileName("attachment; filename=\"ExampleSpreadsheet.xlsx\"; filename*=UTF-8''Example%20Spreadsheet.xlsx"))
        assertEquals("תורות נשק+סע.xlsx", Links.fileName("attachment; filename*=UTF-8''%D7%AA%D7%95%D7%A8%D7%95%D7%AA%20%D7%A0%D7%A9%D7%A7+%D7%A1%D7%A2.xlsx"))
        assertEquals("a.pdf", Links.fileName("attachment; filename=\"a.pdf\""))
        assertNull(Links.fileName(null))
    }
}
