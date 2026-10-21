package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Family members, and the groups about them (Family). */
class FamilyTest {
    private val noa = FamilyMember("נועה", "הבת שלי, כיתה ג׳2", listOf("נועל׳ה"))
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun named() {
        assertTrue(Family.mentions("נועה השאירה אצלנו את הקלמר", noa))
        assertTrue(Family.mentions("הורים של נועל׳ה, דני ותמר", noa))
        // As the model wrote it (on the emulator, 15.10.2026).
        assertTrue(Family.mentions("נועל'ה, דני, תמר", noa))
        assertTrue(Family.mentions("מתנה לנועה", noa))
        assertTrue(Family.mentions("ולנועה", noa))
        assertFalse(Family.mentions("נועם הביא", noa))
        assertFalse(Family.mentions("מנועה", FamilyMember("נוע")))
    }

    @Test
    fun theMessagesAboutThem() {
        val t = at("2026-10-15T08:00")
        val messages = listOf(
            ChatMessage(t, "אורית (המורה)", "מחר כולם להגיע עם חולצה לבנה"),
            ChatMessage(t + 1, "מירב", "נועה השאירה אצלנו את הקלמר שלה"),
            ChatMessage(t + 2, "אורית (המורה)", "הורים של נועל׳ה, דני ותמר - חסר לי אישור"),
            ChatMessage(t + 3, null, "נועה תבוא"),
            ChatMessage(t + 4, "מירב", "🎤 הודעה קולית", voice = VoiceNote(5, transcript = "נועה מוזמנת לשחק אצלנו")),
        )
        assertEquals(listOf(t + 1, t + 2, t + 4), Family.aboutThem(messages, listOf(noa)).map { it.time })
    }

    /** The model's answers (llama.cpp, 15.10.2026), as they came. */
    @Test
    fun theAnswer() {
        val said = """
            אורית (המורה): הורים של נועל׳ה, דני ותמר - חסר לי אישור לטיול השנתי, נא להחזיר עד יום ראשון [2026-10-18]
            מירב: נועה השאירה אצלנו את הקלמר שלה אתמול, אפשר לבוא לאסוף מתי שנוח
            מירב: נועה מוזמנת גם לשחק אצלנו ביום רביעי [2026-10-21] אחרי הצהריים, תגידו לי
        """.trimIndent()
        val reply = """
            - להחזיר אישור לטיול השנתי | 2026-10-18
            - לאסוף את הקלמר של נועה | ללא מועד
            - להשיב אם נועה יכולה לשחק אצל מירב | 2026-10-21
            - לאסוף את הקלמר של נועה | 2026-10-15
        """.trimIndent()
        val tasks = Family.parseAnswer(reply, listOf(noa), said, zone)
        assertEquals(listOf("נועה: להחזיר אישור לטיול השנתי", "לאסוף את הקלמר של נועה", "להשיב אם נועה יכולה לשחק אצל מירב"), tasks.map { it.what })
        assertTrue(tasks.all { it.who == "אני" })
        assertEquals(at("2026-10-18T09:00"), tasks[0].due)
        // Not a date of the messages': none.
        assertNull(tasks[1].due)
        assertEquals(at("2026-10-21T09:00"), tasks[2].due)
        assertTrue(Family.parseAnswer("- אין פעולה נדרשת | 2026-10-15", listOf(noa), said, zone).isEmpty())
        assertTrue(Family.parseAnswer("0", listOf(noa), said, zone).isEmpty())
    }

    @Test
    fun inPlaceOfTheSummarys() {
        val summary = listOf(
            ParsedTask("", "יום ספורט", at("2026-10-16T09:00"), event = true),
            ParsedTask("כולם", "להגיע ליום ספורט עם חולצה לבנה"),
            ParsedTask("דני ותמר", "להחזיר אישור לטיול השנתי"),
            ParsedTask("מירב", "לאסוף את הקלמר של נועה"),
            ParsedTask("הורים של נועל׳ה", "להחזיר אישור"),
        )
        val answer = listOf(ParsedTask("אני", "נועה: להחזיר אישור לטיול השנתי"), ParsedTask("אני", "לאסוף את הקלמר של נועה"))
        assertEquals(
            listOf("יום ספורט", "להגיע ליום ספורט עם חולצה לבנה", "להחזיר אישור לטיול השנתי", "נועה: להחזיר אישור לטיול השנתי", "לאסוף את הקלמר של נועה"),
            Family.withAnswer(summary, answer, listOf(noa)).map { it.what },
        )
    }

    /** "לאסוף את הקלמר של נועה" isn't for "משחק של נועה אצל מירב": her name doesn't link them. */
    @Test
    fun notLinkedByTheName() {
        val t = at("2026-10-15T13:00")
        val tasks = listOf(
            ParsedTask("", "משחק של נועה אצל מירב", at("2026-10-21T09:00"), event = true),
            ParsedTask("אני", "לאסוף את הקלמר של נועה"),
        )
        val linked = Chats.merge(emptyList(), tasks, "", t, t)
        assertTrue(linked.any { it.of != null })
        val notLinked = Chats.merge(emptyList(), tasks, "", t, t, noa.names.toSet())
        assertTrue(notLinked.none { it.of != null })
    }

    /** With their contact: what they write in a group is about them too, and their contact's name finds them. */
    @Test
    fun theirContact() {
        val ofri = FamilyMember("עופרי", "הבת שלי", contact = "עופרי פינחסי 🦄")
        assertTrue("עופרי פינחסי" in ofri.names)
        val t = at("2026-10-15T08:00")
        val messages = listOf(
            ChatMessage(t, "עופרי פינחסי 🦄", "אבא תביא לי מחר את הנעליים לחוג"),
            ChatMessage(t + 1, "המדריכה", "מחר מתחילים ב-5"),
            ChatMessage(t + 2, "המדריכה", "עופרי פינחסי שכחה את הבקבוק"),
        )
        assertEquals(listOf(t, t + 2), Family.aboutThem(messages, listOf(ofri)).map { it.time })
        val (_, user) = Family.prompt(listOf(ofri), "חוג ריקוד", "יום חמישי 2026-10-15", listOf("עופרי פינחסי 🦄: אבא תביא לי מחר את הנעליים לחוג"))
        assertTrue(user, user.contains("כותב/ת בשם \"עופרי פינחסי\""))
        assertTrue(user, user.contains("וגם ההודעות שלו או שלה"))
    }

    @Test
    fun describe() {
        assertEquals("נועה (הבת שלי, כיתה ג׳2; נקרא/ת גם נועל׳ה); איתי", Family.describe(listOf(noa, FamilyMember("איתי"))))
    }

    /** A contact marked as family (21.10.2026): by the contact's name, called by their first nickname. */
    @Test
    fun aContactInTheFamily() {
        val wife = FamilyMember("חיים שלי", "אשתי", listOf("רונית", "רוני"), contact = "חיים שלי")
        assertTrue(wife.isContact)
        assertEquals("רונית", wife.called)
        assertEquals("רונית (אשתי; נקרא/ת גם רוני)", Family.describe(listOf(wife)))
        assertTrue(Family.mentions("רונית הביאה עוגה", wife))
        val (_, user) = Family.prompt(listOf(wife), "הורי הכיתה", "יום רביעי 2026-10-21", listOf("דנה: רונית תביאי מפות"))
        assertTrue(user, user.contains("רונית — אשתי"))
        assertTrue(user, user.contains("ממני או מרונית לעשות"))
        // Without nicknames: the contact's name, as words.
        assertEquals("עופרי פינחסי", FamilyMember("עופרי פינחסי 🦄", "הבת שלי", contact = "עופרי פינחסי 🦄").called)
        // One without a phone is called by their name.
        assertEquals("נועה", noa.called)
    }

    /** Marked as family: the contact's first name, if it is one, as what they're called. */
    @Test
    fun theirFirstName() {
        val daughter = Kinds.apply(ContactProfile(), Kinds.of("הבת שלי")!!)
        assertEquals(listOf("עופרי"), Family.withName(daughter, "עופרי פינחסי 🦄").nicknames)
        assertEquals(emptyList<String>(), Family.withName(Kinds.apply(ContactProfile(), Kinds.of("אשתי")!!), "חיים שלי").nicknames)
        assertEquals(emptyList<String>(), Family.withName(Kinds.apply(ContactProfile(), Kinds.of("אמא")!!), "אמא").nicknames)
        // Not family, or named already: as it was.
        assertEquals(emptyList<String>(), Family.withName(Kinds.apply(ContactProfile(), Kinds.of("חבר")!!), "דני כהן").nicknames)
        assertEquals(listOf("נוני"), Family.withName(daughter.copy(nicknames = listOf("נוני")), "נועה כהן").nicknames)
        // Kept with the profile.
        assertEquals(listOf("עופרי", "עופ"), Profiles.parse(Profiles.json(daughter.copy(nicknames = listOf("עופרי", "עופ"))))!!.nicknames)
        assertEquals(emptyList<String>(), Profiles.parse(Profiles.json(daughter))!!.nicknames)
    }

    /** What a family member's "מי זה?" says they are: for marking their contact when the list went. */
    @Test
    fun theirKindInWords() {
        assertEquals("הבת שלי", Family.kindIn("הבת שלי, כיתה ג׳2")?.label)
        assertEquals("הבן שלי", Family.kindIn("בני הקטן")?.label)
        assertEquals("אשתי", Family.kindIn("אשתי")?.label)
        assertEquals("בת הזוג שלי", Family.kindIn("בת הזוג שלי")?.label)
        assertEquals("אמא", Family.kindIn("אמא שלי")?.label)
        assertEquals("אחות", Family.kindIn("אחותי הגדולה")?.label)
        assertNull(Family.kindIn("השכנה מלמטה"))
        assertNull(Family.kindIn(""))
    }
}
