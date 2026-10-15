package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shopping list (Shopping): lists in messages, requests in reminders, crossing off. */
class ShoppingTest {
    private fun resource(name: String) = javaClass.getResource("/shopping/$name")!!.readText()
    private fun item(text: String, id: Long = 1, time: Long = 100, bought: Long? = null) = ShoppingItem(id, text, time = time, bought = bought)

    /** A real list, sent by WhatsApp (15.10.2026): headlines underlined, amounts at the end. */
    @Test
    fun herList() {
        val list = Shopping.readList(resource("list-1.txt"))!!
        val sections = list.items.groupBy { it.section }.mapValues { (_, v) -> v.map { it.text } }
        assertEquals(listOf("פירות וירקות", "מוצרי חלב", "שונות"), sections.keys.toList())
        assertEquals(
            listOf("תפוא 8", "בננות 3", "קיווי 5", "תפוזים למיץ", "גזר 5", "שרי תמר", "עגבניות תמר 5", "מלפפון 5", "פינק ליידי 4", "אננס", "חסה לאליק"),
            sections["פירות וירקות"],
        )
        assertEquals(
            listOf("חלב 1 נטול ו 2 רגיל", "מילקי 3", "קוטג 3", "יוגורט *עשיר* חלבון 8", "פסטרמה", "גבינת חמד", "שמנת בישול", "רוזה", "גבינה לבנה"),
            sections["מוצרי חלב"],
        )
        assertEquals(
            listOf("מיני פיתות 3", "במבה", "מלפפון חמוצ", "צ'יריוס", "אבקת אפיה", "דפי אורז", "טורטיות", "ביצים 2", "סבון כלים אורגני"),
            sections["שונות"],
        )
        assertEquals(29, list.items.size)
        assertEquals("", list.rest)
    }

    @Test
    fun headlinesAndTalk() {
        val text = """
            תקנה בבקשה:
            *סופר*
            - חלב 3% x2
            - לחם, אם יש מקמח מלא
            ירקות:
            עגבניות, מלפפונים, בצל
            פארם
            1. משחת שיניים
            2. שמפו לנועה
            ותאסוף את נועה ב-4
            תודה ❤️
        """.trimIndent()
        val list = Shopping.readList(text)!!
        assertEquals(
            listOf(
                "סופר" to "חלב 3% x2", "סופר" to "לחם, אם יש מקמח מלא",
                "ירקות" to "עגבניות", "ירקות" to "מלפפונים", "ירקות" to "בצל",
                "פארם" to "משחת שיניים", "פארם" to "שמפו לנועה",
            ),
            list.items.map { it.section to it.text },
        )
        assertEquals("תקנה בבקשה:\nותאסוף את נועה ב-4\nתודה ❤️", list.rest)
    }

    @Test
    fun plainLines() {
        assertEquals(listOf("חלב", "לחם", "ביצים", "קוטג'"), Shopping.readList("חלב\nלחם\nביצים\nקוטג'")!!.items.map { it.text })
        assertEquals(listOf("חלב", "לחם"), Shopping.readList("תקני בדרך:\nחלב\nלחם")!!.items.map { it.text })
        // Emoji, and Keep's boxes: what's ticked there was bought.
        assertEquals(listOf("חלב", "ביצים"), Shopping.readList("☐ חלב\n☑ לחם\n☐ ביצים\n☐ 🥚")?.items?.map { it.text }?.filter { it.isNotEmpty() })
        assertEquals(listOf("אבוקדו", "לימונים", "שום"), Shopping.readList("🥑 אבוקדו\n🍋 לימונים\nשום")!!.items.map { it.text })
    }

    @Test
    fun notALists() {
        assertNull(Shopping.readList("תקנה חלב בדרך"))
        assertNull(Shopping.readList("מה קורה?\nאני בדרך\nתתקשר כשאתה יוצא"))
        assertNull(Shopping.readList("פגישה עם רואה חשבון\nהחתונה של דני\nהטסט לרכב\nהחוג של נועה"))
        assertNull(Shopping.readList("מחר\nבשמונה\nאצל אמא"))
        assertNull(Shopping.readList("היי\nאל תשכח את המפתחות\nאוהבת"))
    }

    @Test
    fun toBuy() {
        assertEquals(listOf("חלב", "לחם", "ביצים"), Shopping.toBuy("לקנות חלב, לחם וביצים בדרך הביתה"))
        assertEquals(listOf("חלב", "לחם"), Shopping.toBuy("לקנות חלב ולחם בדרך מהעבודה כי נגמר"))
        assertEquals(listOf("סוכר וניל"), Shopping.toBuy("לקנות סוכר וניל"))
        assertEquals(listOf("חלב", "לחם"), Shopping.toBuy("לקנות את החלב ואת הלחם"))
        assertEquals(listOf("מתנה לאמא"), Shopping.toBuy("לקנות מתנה לאמא (חיים שלי ביקשה)"))
        assertNull(Shopping.toBuy("להתקשר לאמא"))
        assertNull(Shopping.toBuy("לקנות את מה שברשימה"))
        assertNull(Shopping.toBuy("לקנות את הדברים מרשימת הקניות"))
        // By voice.
        assertEquals(listOf("חלב", "לחם", "שתי חבילות ביצים"), Shopping.itemsIn("תוסיף לרשימה חלב, לחם ושתי חבילות ביצים"))
        assertEquals(listOf("קפה", "פילטרים"), Shopping.itemsIn("לרשימת הקניות: קפה ופילטרים."))
    }

    /** The summary's reminders for what she asked (llama.cpp, 15.10.2026, 3 of 3 alike). */
    @Test
    fun fromTheSummary() {
        val zone = java.time.ZoneId.of("Asia/Jerusalem")
        fun at(d: String, t: String = "09:00") = java.time.LocalDateTime.parse("${d}T$t").atZone(zone).toInstant().toEpochMilli()
        val said = at("2026-10-15", "17:02")
        val (buy, rest) = Shopping.shoppingTasks(
            listOf(
                ParsedTask("אני", "לקנות חלב ולחם בדרך הביתה", at("2026-10-15")),
                ParsedTask("אני", "לקנות שני אבוקדו אם יש טוב", at("2026-10-15")),
                ParsedTask("אני", "לאסוף את אליק מהחוג", at("2026-10-15", "18:00"), timed = true),
                ParsedTask("", "יום הולדת של אמא של אשתי", at("2026-10-16"), event = true),
                ParsedTask("אני", "לקנות מתנה לאמא של אשתי ליום ההולדת", at("2026-10-16")),
                ParsedTask("אני", "לקנות נייר טואלט"),
                ParsedTask("אני", "להביא ביצים", at("2026-10-15")),
                ParsedTask("אני", "להביא את הילדים מהגן"),
                ParsedTask("חיים שלי", "לקנות פרחים"),
            ),
            "תומר", said, zone = zone,
        )
        assertEquals(listOf("חלב", "לחם", "שני אבוקדו", "נייר טואלט", "ביצים"), buy)
        assertEquals(
            listOf("לאסוף את אליק מהחוג", "יום הולדת של אמא של אשתי", "לקנות מתנה לאמא של אשתי ליום ההולדת", "להביא את הילדים מהגן", "לקנות פרחים"),
            rest.map { it.what },
        )
    }

    /** On the emulator the model gave her request to her: what she wrote says it's the user's. */
    @Test
    fun askedOfMe() {
        val zone = java.time.ZoneId.of("Asia/Jerusalem")
        val said = java.time.LocalDateTime.parse("2026-10-15T17:02").atZone(zone).toInstant().toEpochMilli()
        val tasks = listOf(
            ParsedTask("מיכל", "לקנות חלב ולחם בדרך הביתה"),
            ParsedTask("מיכל", "להביא שני אבוקדו אם יש טוב"),
            ParsedTask("מיכל", "לקנות מתנה לגננת"),
        )
        val (buy, rest) = Shopping.shoppingTasks(tasks, "תומר", said, "היי, תקנה חלב ולחם בדרך הביתה\nואם יש אבוקדו טוב תביא שניים\nאני אקנה מתנה לגננת", zone)
        assertEquals(listOf("חלב", "לחם", "שני אבוקדו"), buy)
        assertEquals(listOf("לקנות מתנה לגננת"), rest.map { it.what })
        // Without "תקנה" in what she wrote: hers.
        assertEquals(3, Shopping.shoppingTasks(tasks, "תומר", said, "אני אקנה חלב ולחם", zone).second.size)
    }

    @Test
    fun crossedOff() {
        val open = listOf(item("חלב 1 נטול ו 2 רגיל", 1), item("לחם", 2), item("מלפפון 5", 3), item("מלפפון חמוצ", 4), item("ביצים 2", 5))
        fun crossed(text: String) = Shopping.crossedOff(text).flatMap { Shopping.matching(it, open) }.map { it.text }.distinct()
        assertEquals(listOf("חלב 1 נטול ו 2 רגיל", "לחם"), crossed("קניתי כבר את החלב והלחם"))
        assertEquals(listOf("לחם"), crossed("אל תקנה לחם"))
        assertEquals(listOf("ביצים 2"), crossed("בלי ביצים"))
        assertEquals(listOf("מלפפון 5"), crossed("יש כבר מלפפון"))
        assertEquals(listOf("לחם"), crossed("תוריד את הלחם מהרשימה"))
        assertEquals(listOf("לחם"), crossed("היי. לא צריך לחם, יש בבית"))
        assertEquals(emptyList<String>(), crossed("קנית חלב?"))
        assertEquals(emptyList<String>(), crossed("תקנה חלב"))
        assertEquals(emptyList<String>(), crossed("לא צריך לבוא"))
    }

    @Test
    fun sameThingOnce() {
        val (once, added) = Shopping.merge(listOf(item("ביצים", 1)), listOf(Shopping.Entry("ביצים 2"), Shopping.Entry("2 ביצים"), Shopping.Entry("חלב")), "חיים", 200)
        assertEquals(listOf("2 ביצים", "חלב"), once.map { it.text })
        // Said by voice: the amount in words.
        assertEquals(Shopping.key("ביצים 2"), Shopping.key("שתי חבילות ביצים"))
        assertEquals(Shopping.key("אבוקדו"), Shopping.key("שני אבוקדו"))
        assertTrue(Shopping.key("שמונה") != "")
        assertEquals(listOf("חלב"), added.map { it.text })
        // Bought, then asked for again: back on the list.
        val (again, back) = Shopping.merge(listOf(item("ביצים", 1, bought = 150)), listOf(Shopping.Entry("ביצים")), "חיים", 200)
        assertNull(again.single().bought)
        assertEquals(1, back.size)
        // The same messages summarized again (asked for before it was bought): stays bought.
        val (still, none) = Shopping.merge(listOf(item("ביצים", 1, bought = 150)), listOf(Shopping.Entry("ביצים")), "חיים", 100)
        assertEquals(150L, still.single().bought)
        assertTrue(none.isEmpty())
    }

    @Test
    fun toSend() {
        val items = listOf(
            ShoppingItem(1, "חלב", time = 1), ShoppingItem(2, "תפוא 8", "פירות וירקות", time = 1),
            ShoppingItem(3, "בננות 3", "פירות וירקות", time = 1, bought = 5), ShoppingItem(4, "לחם", time = 2),
        )
        assertEquals("- חלב\n- לחם\n\nפירות וירקות\n- תפוא 8", Shopping.text(items))
    }
}
