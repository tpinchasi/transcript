package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "איך…?": a question in the user's own words finds its topic. */
class HelpTest {
    private fun first(q: String) = Help.search(q).firstOrNull()?.id

    @Test
    fun questionsFindTheirTopics() {
        assertEquals("block", first("איך חוסמים שולח SMS?"))
        assertEquals("myVoice", first("למה כתוב דובר 1 במקום השם שלי"))
        assertEquals("callMinutes", first("כמה דקות מתמללים מכל שיחה"))
        assertEquals("quietEvent", first("איך מבטלים תזכורות לאירוע"))
        assertEquals("unblock", first("איך מחזירים שולח שחסמתי"))
        assertEquals("callMissing", first("למה השיחה לא סוכמה"))
        assertEquals("sendList", first("איך שולחים את רשימת הקניות"))
        assertTrue(Help.search("רשימת קניות").any { it.id == "shopping" })
    }

    @Test
    fun prefixesDontHideAWord() {
        // "ולחסום", "בקבוצה": the word without ו, ב, ל…
        assertTrue(Help.search("ולחסום").any { it.id == "block" })
        // "quietGroup" went with its switch (UX review round 2): a prefixed word of another.
        assertTrue(Help.search("ולבטל תזכורות לאירוע").any { it.id == "quietEvent" })
    }

    @Test
    fun nothingForNothing() {
        assertEquals(emptyList<Help.Topic>(), Help.search(""))
        assertEquals(emptyList<Help.Topic>(), Help.search("איך מה למה"))
    }

    @Test
    fun everyTopicIsWhole() {
        val ids = Help.TOPICS.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        Help.TOPICS.forEach { t ->
            assertTrue(t.id, t.section in Help.SECTIONS && t.title.isNotBlank() && t.body.isNotBlank())
        }
        Help.SECTIONS.forEach { s -> assertTrue(s, Help.TOPICS.any { it.section == s }) }
    }

    @Test
    fun theModelIsGivenOnlyTheTopicsFound() {
        val found = Help.search("איך חוסמים שולח")
        val (system, user) = Help.prompt("איך חוסמים שולח", found)
        assertTrue(system.contains("רק לפי קטעי העזרה"))
        found.forEach { assertTrue(user.contains(it.title)) }
        assertTrue(Help.TOPICS.filter { it !in found }.none { user.contains(it.body) })
    }

    /** With HELP_OUT set, writes the help's sections and questions, as the help shows them, to that JSON
     *  file: for the designer's file of every question and answer (UX review round 3, 27.10.2026). */
    @Test
    fun writeHelp() {
        val out = System.getenv("HELP_OUT") ?: return
        val sections = org.json.JSONArray()
        for (section in Help.SECTIONS) {
            val topics = org.json.JSONArray()
            Help.TOPICS.filter { it.section == section }.forEach { t ->
                topics.put(org.json.JSONObject().put("q", t.title).put("a", t.body).put("go", t.go != null))
            }
            sections.put(org.json.JSONObject().put("title", section).put("topics", topics))
        }
        java.io.File(out).writeText(sections.toString())
    }
}
