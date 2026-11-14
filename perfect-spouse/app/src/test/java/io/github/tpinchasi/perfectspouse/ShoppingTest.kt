package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /** The same thing in another number is one item; its amount stays (asked for, 30.10.2026). */
    @Test
    fun oneItemWhateverItsNumber() {
        assertEquals(Shopping.key("בננה 3"), Shopping.key("בננות"))
        assertEquals(Shopping.key("עגבנייה"), Shopping.key("עגבניות"))
        assertEquals(Shopping.key("תפוח"), Shopping.key("תפוחים"))
        assertEquals(Shopping.key("מלפפון"), Shopping.key("ומלפפונים"))
        assertEquals(Shopping.key("זית"), Shopping.key("זיתים"))
        assertEquals(Shopping.key("ביצה"), Shopping.key("ביצים"))
        assertEquals(Shopping.key("חלב"), Shopping.key("עוד חלב"))
        assertEquals(Shopping.key("בננות"), Shopping.key("קצת יותר בננות"))
        assertTrue(Shopping.key("תותים קפואים") != Shopping.key("תותים"))
        assertTrue(Shopping.key("חלה") != Shopping.key("חלב"))
        assertTrue(Shopping.key("וניל") != Shopping.key("ניל"))
        val (list, added) = Shopping.merge(listOf(item("בננה 3")), listOf(Shopping.Entry("בננות")), "חיים שלי", 200)
        assertEquals(listOf("בננה 3"), list.map { it.text })
        assertTrue(added.isEmpty())
        // Crossed off whatever the number: "קניתי בננות".
        assertEquals(listOf(1L), Shopping.matching("בננות", listOf(item("בננה 3"))).map { it.id })
    }

    private val her = "חיים שלי"
    private fun at(t: String) = java.time.LocalTime.parse(t).toSecondOfDay() * 1000L

    /** 29.10.2026, the morning after her list (her messages "1:", mine "0:"). */
    private val morning by lazy {
        listOf(
            "09:16:06" to "1:תפוא שק", "09:27:18" to "1:שמנת מתוקה\nפדישור", "09:47:41" to "1:זיתים",
            "10:09:58" to "0:למה צריוס?", "10:10:04" to "0:חשבתי שיש קורנפלקס", "10:10:22" to "1:לא יודעת איזה יש",
            "10:10:27" to "1:כמה פיטנס שוקולד קנית?", "10:15:07" to "0:יש מפה, למה עוד?", "10:15:25" to "1:אין לבנה",
            "10:15:32" to "1:זה בשביל שיתחפש בשבת לרוח רפאים...", "10:18:17" to "0:שניצל תירס? חלבון?", "10:18:27" to "1:חלבון אפשר..",
            "10:18:56" to "0:חלבון אין אני רואה", "10:19:09" to "1:אז לא", "10:19:30" to "0:יש כזה", "10:19:45" to "0:לקנות?",
            "10:20:10" to "1:לא צריך", "10:20:12" to "1:יש לי עוד קצת", "10:20:23" to "0:כמה גחנון?", "10:20:27" to "0:6 או 12?",
            "10:21:05" to "1:6 שלמים ונחצה אותם", "10:21:40" to "0:פירות קפואים?", "10:22:22" to "0:יש אננס, תותים",
            "10:22:23" to "1:שנ", "10:22:23" to "1:שניה", "10:24:25" to "1:כן תביא תותים קפואים",
            "10:24:41" to "1:ואולי קצת יותר בננות ואז נוכל להוסיף לשייק",
        ).map { (t, s) -> ChatMessage(at(t), if (s[0] == '1') her else null, s.substring(2)) }
    }

    /** What each of her messages that morning added by rules (none of mine do). */
    @Test
    fun aListStaysOpen() {
        val chat = morning
        val added = chat.mapIndexed { i, m -> m.text to Shopping.addsToOpenList(m, chat.take(i)) }.filter { it.second.isNotEmpty() }
        assertEquals(
            listOf(
                "תפוא שק" to listOf("תפוא שק"),
                "שמנת מתוקה\nפדישור" to listOf("שמנת מתוקה", "פדישור"),
                // "זיתים", a word alone that isn't one of the groceries: the model's (theModelIsAskedAboutSentences).
                "אין לבנה" to listOf("לבנה"),
                "כן תביא תותים קפואים" to listOf("תותים קפואים"),
            ),
            added,
        )
    }

    /** Not things to buy, with a list open. */
    @Test
    fun talkIsntAdded() {
        fun adds(text: String) = Shopping.addsToOpenList(ChatMessage(1_000_000, "חיים שלי", text), emptyList())
        for (t in listOf("אין בעיה", "אוהבת אותך", "איפה אתה", "אני בדרך", "תביא את נועה מהגן", "שכחתי", "בסדר", "חח", "מתי אתה חוזר", "👍"))
            assertEquals(t, emptyList<String>(), adds(t))
        assertEquals(listOf("במבה"), adds("גם במבה"))
        assertEquals(listOf("חלב", "לחם"), adds("חלב, לחם"))
        // Open: for 24 hours after the last thing on it from her, 3 days while something from her is to buy.
        val hour = 3600_000L
        val bought = listOf(ShoppingItem(1, "חלב", from = her, time = 0, bought = hour))
        assertTrue(Shopping.openList(bought, her, 23 * hour))
        assertTrue(!Shopping.openList(bought, her, 25 * hour))
        val toBuy = listOf(ShoppingItem(1, "חלב", from = her, time = 0))
        assertTrue(Shopping.openList(toBuy, her, 71 * hour))
        assertTrue(!Shopping.openList(toBuy, her, 73 * hour))
        assertTrue(!Shopping.openList(toBuy, "מישהו", 1000))
    }

    /** That morning, the model is asked about one message: the bananas. The rest the rules took, or are a word, or answer me. */
    @Test
    fun theModelIsAskedAboutSentences() {
        val list = listOf(ShoppingItem(1, "תפוא 8", from = her, time = at("09:16:06") - 15 * 3600_000L))
        val asked = morning.filterIndexed { i, m -> Shopping.toAsk(m, morning.take(i), list, her) }.map { it.text }
        assertEquals(listOf("זיתים", "ואולי קצת יותר בננות ואז נוכל להוסיף לשייק"), asked)
        // No list open: none.
        assertTrue(morning.none { Shopping.toAsk(it, emptyList(), emptyList(), her) })
    }

    /** Her messages of 4.11.2026 that went on the list by rules, and shouldn't have: the model is asked now. */
    @Test
    fun notThingsToBuy() {
        val notice = "שלום הורים יקרים,\nמחר מתקיים מפגש הכנה:\nמפגש א'-ב' 16:10-17:00\nמפגש ג'-ד' 15:15-16:10\nההגעה והחזרה למפגש באחריות ההורים\nבהצלחה לכולנו"
        val errands = "ביטוח\nבנים למיסים\nחשבון חשמל\nגז\nארנונה"
        for (text in listOf(notice, errands)) {
            assertEquals(false, Shopping.readList(text)?.sure)
            // Asked of the model, list open or not.
            assertTrue(Shopping.toAsk(ChatMessage(1_000_000, her, text), emptyList(), emptyList(), her))
        }
        // Her list, groceries, an asking line: sure, on the list at once, not asked.
        assertEquals(true, Shopping.readList(resource("list-1.txt"))?.sure)
        assertEquals(true, Shopping.readList("חלב\nלחם\nביצים\nקוטג'")?.sure)
        assertEquals(true, Shopping.readList("תקני בדרך:\nמגבות\nנרות")?.sure)
        // A word alone, with her list open: a grocery by rules, any other the model's.
        val open = listOf(ShoppingItem(1, "חלב", from = her, time = 999_000))
        fun adds(text: String) = Shopping.addsToOpenList(ChatMessage(1_000_000, her, text), emptyList())
        assertEquals(listOf("לחם"), adds("לחם"))
        for (word in listOf("ביטוח", "לקלוד")) {
            assertEquals(emptyList<String>(), adds(word))
            assertTrue(Shopping.toAsk(ChatMessage(1_000_000, her, word), emptyList(), open, her))
        }
        // Talk isn't asked about.
        assertTrue(!Shopping.toAsk(ChatMessage(1_000_000, her, "בסדר"), emptyList(), open, her))
    }

    /** Only what the message names goes on: not a thing the model adds of its own. */
    @Test
    fun onlyWhatItNames() {
        // `home`: the answer to "is there some at home already?" (Shopping.AT_HOME).
        class Fixed(val p: Float, val answer: String, val home: Float = 0f) : Misheard.Asker {
            override fun ask(system: String, user: String, maxTokens: Int) = answer
            override fun yes(system: String, user: String) = if ("כבר יש" in user) home else p
        }
        val bananas = "ואולי קצת יותר בננות ואז נוכל להוסיף לשייק"
        assertEquals(listOf("בננות"), Shopping.inSentence(Fixed(0.9f, "בננות, תותים"), her, bananas))
        assertEquals(listOf("סבון כלים"), Shopping.inSentence(Fixed(0.9f, "סבון כלים."), her, "נראה לי שנגמר לנו הסבון כלים"))
        assertEquals(listOf("קוטג'"), Shopping.inSentence(Fixed(0.9f, "\"קוטג'\""), her, "היה טוב אם תיקח גם קוטג' לילדים"))
        assertEquals(listOf("לחם"), Shopping.inSentence(Fixed(0.9f, "לחם"), her, "תעבור גם במאפייה ותיקח לחם"))
        assertEquals(emptyList<String>(), Shopping.inSentence(Fixed(0.3f, "בננות"), her, bananas))
        // Some at home already, by the talk around it: not on the list (S25, 12.11.2026).
        val before = listOf("אני: דרך אגב, צריך להכין שניצלים", "אני: נגמר")
        assertEquals(emptyList<String>(), Shopping.inSentence(Fixed(0.9f, "פירורית", home = 0.9f), her, "יש פירורית", before, listOf("אני: נראה לי שכן")))
    }

    /** The talk around a message: the half hour before (the last few), the ten minutes after (the first few). */
    @Test
    fun talkAround() {
        val min = 60_000L
        val m = ChatMessage(100 * min, her, "יש פירורית")
        val chat = listOf(
            ChatMessage(10 * min, her, "long ago"), ChatMessage(95 * min, null, "צריך להכין שניצלים"), ChatMessage(96 * min, null, "נגמר"),
            m, ChatMessage(101 * min, null, "נראה לי שכן"), ChatMessage(102 * min, her, "יש."), ChatMessage(130 * min, her, "later"),
        )
        val (before, after) = Shopping.talkAround(chat, m, her)
        assertEquals(listOf("אני: צריך להכין שניצלים", "אני: נגמר"), before)
        assertEquals(listOf("אני: נראה לי שכן", "$her: יש."), after)
    }

    /** A thing the summary took to buy is kept only if the word it is was written (S25, 12.11.2026: "חצאית ברבע"). */
    @Test
    fun written() {
        assertFalse(Shopping.written("חצאית ברבע", "חיים שלי: תוכל לקחת את קיקי?\nחיים שלי: צריך חצאת ברבע ל"))
        assertTrue(Shopping.written("לחם", "חיים שלי: תעבור במאפייה ותיקח לחם"))
        assertTrue(Shopping.written("חלב", "חיים שלי: וחלב"))
        assertTrue(Shopping.written("בננות", "חיים שלי: תביא גם בננה"))
        assertTrue(Shopping.written("קוטג'", "חיים שלי: צריך קוטג"))
        assertTrue(Shopping.written("סבון כלים", "חיים שלי: נגמר הסבון"))
    }
}
