package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SignUpsTest {
    private val today = LocalDate.of(2026, 10, 18)

    /** A grid from rows of cells ("" for none), numbered from `first`. */
    private fun grid(vararg rows: List<String>, first: Int = 1, title: String = "גיליון1", merged: List<Pair<IntRange, IntRange>> = emptyList()) =
        Documents.Grid(
            title,
            rows.withIndex().associate { (i, r) -> (first + i) to r.withIndex().filter { it.value.isNotEmpty() }.associate { it.index to it.value }.toSortedMap() }
                .filterValues { it.isNotEmpty() }.toSortedMap(),
            merged,
        )

    /** Turns on dates: each empty name cell from today on, a row once; the family's rows are theirs; a merged cell isn't free. */
    @Test
    fun turnsOnDates() {
        val g = grid(
            listOf("תורנויות נשק וסע - נובמבר"),
            listOf("תאריך", "יום", "הורה מלווה 1", "הורה מלווה 2"),
            listOf("15.10.2026", "ה׳", "", ""),
            listOf("2.11.2026", "ב׳", "תמר", ""),
            listOf("3.11.2026", "ג׳", "", ""),
            listOf("4.11.2026", "ד׳", "נועה פינחסי", "רון"),
            listOf("5.11.2026", "ה׳", "", ""),
            merged = listOf((7..7) to (2..3)),
        )
        val found = SignUps.find(listOf(g), today, listOf("נועה"), "פינחסי")
        assertEquals(listOf("נועה פינחסי — יום ד׳ 4.11"), found.mine)
        assertEquals(listOf(4 to 3, 5 to 2, 5 to 3), found.free.map { it.row to it.column })
        assertEquals(listOf("יום ב׳ 2.11", "יום ג׳ 3.11"), SignUps.rows(found).map { it.label })
        val first = found.free.first()
        assertEquals(LocalDate.of(2026, 11, 2), first.date)
        assertEquals("הורה מלווה 2", first.heading)
        assertEquals(listOf("תמר"), first.others)
        assertEquals("'גיליון1'!D4", SignUps.a1(first))
    }

    /** A registration as the sheet is now: in its cell; moved by hand to another date, and the event follows; gone; no telling. */
    @Test
    fun registrationTraced() {
        fun sheet(second: String, fourth: String) = grid(
            listOf("תאריך", "יום", "הורה מלווה 1", "הורה מלווה 2"),
            listOf("2.11.2026", "ב׳", "תמר", second),
            listOf("3.11.2026", "ג׳", "", ""),
            listOf("4.11.2026", "ד׳", fourth, "רון"),
        )
        val r = SignUps.Registration("sheet", "גיליון1", 2, 3, "נועה")
        assertEquals(SignUps.Trace.Kept, SignUps.trace(listOf(sheet("נועה", "")), r, today))
        assertEquals(SignUps.Trace.Gone, SignUps.trace(listOf(sheet("", "")), r, today))
        assertNull(SignUps.trace(listOf(sheet("", "")), r.copy(tab = "אחר"), today))
        val moved = SignUps.trace(listOf(sheet("", "נועה")), r, today) as SignUps.Trace.Moved
        assertEquals(4 to 2, moved.slot.row to moved.slot.column)
        assertEquals(LocalDate.of(2026, 11, 4), moved.slot.date)
        assertEquals("הורה מלווה 1", moved.slot.heading)
        assertEquals(listOf("רון"), moved.slot.others)
        // The event made for the turn, then moved with it: the same event, on the new date, reminded of the evening before.
        val zone = ZoneId.of("Asia/Jerusalem")
        val event = SignUps.made("הסעות", r, SignUps.Slot("גיליון1", 2, 3, "יום ב׳ 2.11", LocalDate.of(2026, 11, 2), "הורה מלווה 2", listOf("תמר")), 1000, zone)
        assertTrue(event.event)
        assertEquals("הסעות — נועה", event.what)
        assertEquals(LocalDate.of(2026, 11, 1).atStartOfDay(zone).withHour(20).toInstant().toEpochMilli(), event.due)
        val after = SignUps.moved(event, r, moved.slot, zone)
        assertEquals(event.id, after.id)
        assertEquals("הסעות — נועה", after.what)
        assertEquals(LocalDate.of(2026, 11, 4).atStartOfDay(zone).toInstant().toEpochMilli(), after.at)
        assertEquals(LocalDate.of(2026, 11, 3).atStartOfDay(zone).withHour(20).toInstant().toEpochMilli(), after.due)
        assertEquals(SignUps.Registration("sheet", "גיליון1", 4, 2, "נועה"), SignUps.Registration.decode(after.signUp))
        // A row of words instead: a task, named after the row.
        val words = SignUps.Slot("גיליון1", 6, 2, "כיבוד · עוגה", null, "מי מביא", emptyList())
        val task = SignUps.made("מסיבת כיתה", r, words, 1000, zone)
        assertFalse(task.event)
        assertEquals("מסיבת כיתה: כיבוד · עוגה", task.what)
        assertEquals("מסיבת כיתה: שתייה", SignUps.moved(task, r, words.copy(row = 7, label = "שתייה"), zone).what)
    }

    /** Whose cell: the name alone, with the family's last name, an initial, or "של"; not another child with the same first name. */
    @Test
    fun whoseCell() {
        val names = listOf("נועה", "נועי", "Tomer")
        for (cell in listOf("נועה", " נועה ", "נועה פינחסי", "פינחסי נועה", "נועה פ.", "אבא של נועה", "ההורים של נועי", "ונועה", "tomer", "נועה (3)"))
            assertTrue(cell, SignUps.ours(cell, names, "פינחסי"))
        for (cell in listOf("נועה כהן", "נועה פינחסי", "תומר", "", "אבא של נועם", "Tom", "הנועה שלנו"))
            assertFalse(cell, SignUps.ours(cell, names, ""))
        assertFalse(SignUps.ours("נועה כהן", names, "פינחסי"))
        assertTrue(SignUps.ours("Tomer Pinchassi", names, "Pinchassi"))
        assertFalse(SignUps.ours("Tomer Pinchassi", names, "פינחסי"))
        // A namesake in the sheet no longer makes it signed up in: her row is someone else's, its free cell is free.
        val g = grid(
            listOf("תאריך", "הורה מלווה 1", "הורה מלווה 2"),
            listOf("2.11.2026", "נועה כהן", ""),
            listOf("3.11.2026", "", "נועה פינחסי"),
            listOf("4.11.2026", "רון", "דנה"),
        )
        val found = SignUps.find(listOf(g), today, listOf("נועה"), "פינחסי")
        assertEquals(listOf("נועה פינחסי — יום ג׳ 3.11"), found.mine)
        assertEquals(listOf(2 to 2), found.free.map { it.row to it.column })
    }

    /** Things to bring: the column for names by its heading, a row by its words (with its amount, not its notes). */
    @Test
    fun thingsToBring() {
        val g = grid(
            listOf("מה להביא", "כמות", "מי מביא?", "הערות"),
            listOf("עוגה", "2", "", "בלי אגוזים"),
            listOf("שתייה", "3 בקבוקים", "דני"),
            listOf("צלחות וכוסות", "", ""),
            listOf("פירות", "", "אבא של נועה"),
        )
        val found = SignUps.find(listOf(g), today, listOf("נועה"))
        assertEquals(listOf("עוגה · 2", "צלחות וכוסות"), found.free.map { it.label })
        assertTrue(found.free.all { it.date == null && it.column == 2 && it.heading == "מי מביא?" })
        assertEquals(listOf("אבא של נועה — פירות"), found.mine)
    }

    /** Not a sign-up sheet: no column for names (a budget), or too many (a wide table). */
    @Test
    fun notASignUpSheet() {
        val budget = grid(listOf("סעיף", "סכום"), listOf("מתנה למורה", "300"), listOf("מסיבה", "450"))
        assertTrue(SignUps.find(listOf(budget), today, emptyList()).free.isEmpty())
        val wide = grid(listOf("תאריך") + (1..8).map { "הורה $it" }, listOf("1.11.2026"), listOf("2.11.2026"), listOf("3.11.2026"))
        assertTrue(SignUps.find(listOf(wide), today, emptyList()).free.isEmpty())
    }

    @Test
    fun headingsForNames() {
        listOf("מי מביא?", "שם ההורה", "ההורה", "Parent name", "מתנדבים", "הורה מלווה 1").forEach { assertTrue(it, SignUps.forNames(it)) }
        listOf("מה להביא", "כמות", "תאריך", "הערות").forEach { assertFalse(it, SignUps.forNames(it)) }
    }

    /** Day first; without a year, the nearest; not a time. */
    @Test
    fun dates() {
        assertEquals(LocalDate.of(2026, 11, 10), SignUps.date("10.11", today))
        assertEquals(LocalDate.of(2027, 1, 5), SignUps.date("5.1", today))
        assertEquals(LocalDate.of(2026, 11, 10), SignUps.date("יום ג׳ 10/11/26", today))
        assertEquals(LocalDate.of(2026, 11, 10), SignUps.date("2026-11-10", today))
        assertNull(SignUps.date("12:30", today))
        assertNull(SignUps.date("30.2", today))
    }

    @Test
    fun cells() {
        assertEquals(listOf("A", "Z", "AA", "ZZ", "AAA"), listOf(0, 25, 26, 701, 702).map(SignUps::letters))
        assertEquals("'Dan''s'!C9", SignUps.a1(SignUps.Slot("Dan's", 9, 2, "x", null, "", emptyList())))
        assertEquals("%27%D7%A0%D7%95%D7%91%D7%9E%D7%91%D7%A8%27%21C9", GoogleSheets.encode("'נובמבר'!C9"))
        assertEquals("נועה", GoogleSheets.valueOf("""{"range":"A1","majorDimension":"ROWS","values":[["נועה"]]}"""))
        assertEquals("", GoogleSheets.valueOf("""{"range":"A1","majorDimension":"ROWS"}"""))
        assertEquals("1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms", GoogleSheets.id("https://docs.google.com/spreadsheets/d/1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms/edit#gid=0"))
        assertNull(GoogleSheets.id("https://docs.google.com/spreadsheets/d/e/2PACX-1vQabcdefghijklmnopqrstuvwxyz/pubhtml"))
    }

    /** The child's name with the user's family name, in a group about one child; else the user's own. */
    @Test
    fun whatToWrite() {
        assertEquals("נועה פינחסי", SignUps.nameToWrite("תומר פינחסי", listOf(FamilyMember("נועה"))))
        assertEquals("נועה פינחסי", SignUps.nameToWrite("תומר פינחסי", listOf(FamilyMember("נועה פינחסי"))))
        assertEquals("תומר פינחסי", SignUps.nameToWrite("תומר פינחסי", listOf(FamilyMember("נועה"), FamilyMember("איתי"))))
    }

    /** An Excel file's cells where they are: rows by their number, merged cells. */
    @Test
    fun gridFromExcel() {
        val f = File.createTempFile("grid", ".xlsx").apply {
            deleteOnExit()
            ZipOutputStream(outputStream()).use { z ->
                fun put(path: String, xml: String) { z.putNextEntry(ZipEntry(path)); z.write(xml.toByteArray()); z.closeEntry() }
                put("xl/workbook.xml", """<?xml version="1.0"?><workbook xmlns:r="r"><sheets><sheet name="נובמבר" r:id="rId1"/></sheets></workbook>""")
                put("xl/_rels/workbook.xml.rels", """<?xml version="1.0"?><Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""")
                put("xl/worksheets/sheet1.xml", """<?xml version="1.0"?><worksheet><sheetData>
<row r="3"><c r="A3" t="inlineStr"><is><t>תאריך</t></is></c><c r="C3" t="inlineStr"><is><t>הורה</t></is></c></row>
<row r="7"><c r="A7" t="inlineStr"><is><t>2.11</t></is></c></row>
</sheetData><mergeCells count="1"><mergeCell ref="B7:C7"/></mergeCells></worksheet>""")
            }
        }
        val g = Documents.grids(f).single()
        assertEquals("נובמבר", g.title)
        assertEquals(listOf(3, 7), g.rows.keys.toList())
        assertEquals(mapOf(0 to "תאריך", 2 to "הורה"), g.rows[3])
        assertTrue(g.isMerged(7, 2))
        assertFalse(g.isMerged(7, 0))
    }

    /** A picnic's list with no heading row (the class's group, 29.10.2026): told by its shape. */
    @Test
    fun aListWithNoHeadings() {
        val g = grid(
            listOf("פיתות חצי", "עילם רויזמן"),
            listOf("פיתות חצי", "תום"),
            listOf("חצי קילו חומוס", "גולי"),
            listOf("סלט", "אייל"),
            listOf("ירקות חתוכים", ""),
            listOf("גבינות", ""),
            listOf("חמוצים", "שי צפנת"),
            listOf("גחנון", "זוהר"),
            listOf("בורקסים", ""),
            listOf("ביצים קשות", ""),
            listOf("פירות חתוכים", ""),
        )
        val found = SignUps.find(listOf(g), today, listOf("זוהר"), "פינחסי")
        assertEquals(listOf("ירקות חתוכים", "גבינות", "בורקסים", "ביצים קשות", "פירות חתוכים"), SignUps.rows(found).map { it.label })
        assertEquals(listOf("זוהר — גחנון"), found.mine)
        assertEquals("", SignUps.rows(found).first().heading)
    }

    /** The same with a heading for its things, but none for names ("פריט | ילד"): the heading isn't a row. */
    @Test
    fun aListWithAHeadingForItsThingsOnly() {
        val g = grid(listOf("פריט", "ילד"), listOf("עוגה", "נועה"), listOf("שתייה", ""), listOf("צלחות", "רון"), listOf("מפיות", ""))
        val found = SignUps.find(listOf(g), today, emptyList())
        assertEquals(listOf("שתייה", "מפיות"), SignUps.rows(found).map { it.label })
        assertEquals("ילד", SignUps.rows(found).first().heading)
    }

    /** Not a list to sign up in: a phone list (digits), and a table with nothing empty. */
    @Test
    fun notEveryTableIsAList() {
        val phones = grid(listOf("רון", "050-1234567"), listOf("תמר", "052-7654321"), listOf("גיל", ""), listOf("דנה", "054-1111111"))
        assertTrue(SignUps.find(listOf(phones), today, emptyList()).free.isEmpty())
        val full = grid(listOf("עוגה", "נועה"), listOf("שתייה", "רון"), listOf("צלחות", "גיל"), listOf("מפיות", "דנה"))
        assertTrue(SignUps.find(listOf(full), today, emptyList()).free.isEmpty())
    }
}
