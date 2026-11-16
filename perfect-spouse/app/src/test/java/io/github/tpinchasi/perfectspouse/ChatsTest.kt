package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatsTest {
    @Test
    fun tasksAreSplitFromTheSummary() {
        val reply = """
            **בקצרה:** דנה מחכה להצעת המחיר.
            **עיקרי הדברים:**
            * המחיר עלה ל-12,000 ש"ח.
            **תזכורות:**
            - אני: לשלוח לדנה את הצעת המחיר | 2026-10-15 10:30
            - דנה: לאשר את התאריך | 2026-10-16
            - אני: לבדוק את החוזה
        """.trimIndent()
        val (summary, tasks) = Chats.parseTasks(reply, utc)
        assertEquals("**בקצרה:** דנה מחכה להצעת המחיר.\n**עיקרי הדברים:**\n* המחיר עלה ל-12,000 ש\"ח.", summary)
        assertEquals(
            listOf(
                ParsedTask("אני", "לשלוח לדנה את הצעת המחיר", at("2026-10-15T10:30:00Z"), timed = true),
                ParsedTask("דנה", "לאשר את התאריך", at("2026-10-16T09:00:00Z")),  // no time: 9:00
                ParsedTask("אני", "לבדוק את החוזה", null),
            ),
            tasks,
        )
    }

    private val utc = java.time.ZoneOffset.UTC

    /** 3.11.2026: a reminder line opening with a date became the task "11.2026" — "03." taken for a list's number. */
    @Test
    fun aDateOpeningTheLineIsWhenNotTheTask() {
        val (_, tasks) = Chats.parseTasks(
            "**תזכורות:**\n- 03.11.2026\n- 03.11.2026: תשלום עבור השיעור\n1. אני: לבקש קבלה | 2026-11-03\n2) דנה: להביא את הספר\n- אני: להתקשר ב-20:30 | 2026-11-04",
            utc,
        )
        assertEquals(
            listOf(
                // The date alone: nothing to do. Before the colon: when, not who.
                ParsedTask("", "תשלום עבור השיעור", at("2026-11-03T09:00:00Z")),
                ParsedTask("אני", "לבקש קבלה", at("2026-11-03T09:00:00Z")),
                ParsedTask("דנה", "להביא את הספר", null),
                // A time's colon isn't who's (its hour is the "when" column's, as ever: none there, 9:00).
                ParsedTask("אני", "להתקשר ב-20:30", at("2026-11-04T09:00:00Z")),
            ),
            tasks.map { it.copy(why = null) },
        )
    }

    /** 14.11.2026: "(אירועים חדשים מההודעות)" under the reminders became a task; a line wholly in brackets is an aside. */
    @Test
    fun aLineInBracketsIsNotAnItem() {
        val (_, tasks) = Chats.parseTasks(
            "**אירועים:**\n- 0\n**תזכורות:**\n- אני: להביא לזוזו מברשת שניים\n(אירועים חדשים מההודעות)\n- [אין]\n- אני: להתקשר לרופא (בבוקר)",
            utc,
        )
        assertEquals(listOf("להביא לזוזו מברשת שניים", "להתקשר לרופא (בבוקר)"), tasks.map { it.what })
    }

    /** A task from a picture I sent is background, though my wife says "משימה" and "אירוע" herself; an invitation I sent is an event still (22.10.2026). */
    @Test
    fun whatISentIsBackgroundWhateverKindItIsCalled() {
        var t = 1_000_000L
        fun her(s: String) = ChatMessage(t++, "רונית", s, linked = true)
        fun me(s: String) = ChatMessage(t++, null, s, linked = true)
        fun pic(s: String) = ChatMessage(t++, null, "📷 תמונה", media = MediaNote("image", text = s), linked = true)
        val messages = listOf(
            her("למשל נועה אמרה שהכינה לדן מלא משימות ושלחה לו בווטסאפ"),
            me("אני צריך לקנות מתנה לחתונה"),
            her("לא צריך התראות על דברים שהם לא משימה/אירוע חדש"),
            her("יום חשיפה בבית הספר יתקיים ביום רביעי 25.11.2026, בשעה 09:00."),
            pic("Save the Date Noa & Dan נועה ודן 23.12.26 י״ב בטבת"),
            her("מאיפה זה"),
            pic("Save the Date 23.12.26 י״ב בבת שלום לכם. הדוד כולנו בטובה שבע טובה"),
        )
        val wedding = ParsedTask("", "אירוע של נועה ודן בטבת", 2_000_000L, event = true)
        val garbled = ParsedTask("", "אירוע של הדוד בטבת", 2_000_000L, event = true)
        val openDay = ParsedTask("", "יום חשיפה בבית הספר", 2_000_000L, true, event = true)
        val mine = ParsedTask("אני", "משימה: לקנות מתנה לחתונה", null)
        assertEquals(listOf(wedding, garbled, openDay), Chats.withoutSent(listOf(wedding, garbled, openDay, mine), messages, "תומר"))
    }

    /** "למה: …" on a line, with or without its label; a time or a repeat isn't one. */
    @Test
    fun theReasonOnALine() {
        assertEquals("הזמנה בתמונה", Chats.whyOf("- חתונה של נועה ודן | 2026-12-23 20:00 | למה: הזמנה בתמונה."))
        assertEquals("Save the Date", Chats.whyOf("- אירוע של נועה ודן | 2026-12-23 | Save the Date."))
        assertEquals("לקניות", Chats.whyOf("- רונית: להוסיף במבה | 0 | לקניות"))
        assertNull(Chats.whyOf("- אני: להתקשר | 2026-10-23 | חוזר: כל שבוע"))
        assertNull(Chats.whyOf("- אני: להתקשר | 2026-10-23"))
        val (_, tasks) = Chats.parseTasks("**אירועים:**\n- חתונה של נועה ודן | 2026-12-23 20:00 | למה: הזמנה בתמונה\n**תזכורות:**\n- אני: לקנות מתנה | 2026-12-20 | why: the invitation", utc)
        assertEquals(listOf(
            ParsedTask("", "חתונה של נועה ודן", at("2026-12-23T20:00:00Z"), timed = true, event = true, why = "הזמנה בתמונה"),
            ParsedTask("אני", "לקנות מתנה", at("2026-12-20T09:00:00Z"), why = "the invitation"),
        ), tasks)
    }

    /** Each item with the messages its words came from: a picture by what was read in it. */
    @Test
    fun theMessagesAnItemCameFrom() {
        var t = 1_000_000L
        fun her(s: String) = ChatMessage(t++, "רונית", s, linked = true)
        fun pic(s: String) = ChatMessage(t++, null, "📷 תמונה", media = MediaNote("image", text = s), linked = true)
        val messages = listOf(
            her("מה שלומך"),
            her("יום חשיפה בבית הספר יתקיים ביום רביעי 25.11.2026, בשעה 09:00."),
            pic("Save the Date Noa & Dan נועה ודן 23.12.26 י״ב בטבת"),
            her("מאיפה זה"),
        )
        val wedding = ParsedTask("", "אירוע של נועה ודן בטבת", 2_000_000L, event = true, why = "Save the Date")
        val openDay = ParsedTask("", "יום חשיפה בבית הספר", 2_000_000L, true, event = true)
        val none = ParsedTask("אני", "לנוח", null)
        val out = Chats.withSources(listOf(wedding, openDay, none), messages, "תומר")
        assertEquals(listOf("תומר: [תמונה] Save the Date Noa & Dan נועה ודן 23.12.26 י״ב בטבת"), out[0].sources)
        assertEquals(listOf("רונית: יום חשיפה בבית הספר יתקיים ביום רביעי 25.11.2026, בשעה 09:00."), out[1].sources)
        assertEquals(emptyList<String>(), out[2].sources)
    }
    private fun at(iso: String) = java.time.Instant.parse(iso).toEpochMilli()

    @Test
    fun oldTaskHeadingAndBadDates() {
        val (_, tasks) = Chats.parseTasks("**Tasks:**\n- Me: pay the invoice | 2026-13-45\n- Dana: call (2026-10-15)", utc)
        assertEquals(listOf(ParsedTask("Me", "pay the invoice", null), ParsedTask("Dana", "call", at("2026-10-15T09:00:00Z"))), tasks)
    }

    /** "00:00" is a day without a time: the model wrote it for a courier's "עד 13:00" (16.10.2026). */
    @Test
    fun midnightIsNoTime() {
        val (_, tasks) = Chats.parseTasks("**אירועים:**\n- משלוח מ-HFD מגיע | 2026-10-16 00:00\n- מסיבה | 2026-10-17 0:00", utc)
        assertEquals(
            listOf(
                ParsedTask("", "משלוח מ-HFD מגיע", at("2026-10-16T09:00:00Z"), event = true),
                ParsedTask("", "מסיבה", at("2026-10-17T09:00:00Z"), event = true),
            ),
            tasks,
        )
    }

    /** "| חוזר: כל יום שלישי": a suggestion on the reminder, not a date. */
    @Test
    fun saidToRepeat() {
        val (_, tasks) = Chats.parseTasks("**תזכורות:**\n- אני: לאסוף את נועה מהחוג | 2026-10-20 17:00 | חוזר: כל יום שלישי\n- אני: לקנות חלב", utc)
        assertEquals("week:2", tasks[0].repeat)
        assertEquals(at("2026-10-20T17:00:00Z"), tasks[0].due)
        assertEquals("לאסוף את נועה מהחוג", tasks[0].what)
        assertNull(tasks[1].repeat)
        // No day, an hour (as the model wrote it, 17.10.2026): today at that hour.
        val (_, pills) = Chats.parseTasks("**תזכורות:**\n- אני: להזכיר לאמא לקחת את הכדור כל ערב | חוזר: כל ערב ב-21:00", utc)
        assertEquals("day", pills[0].repeat)
        assertEquals(java.time.LocalDate.now(utc).atTime(21, 0).toInstant(utc).toEpochMilli(), pills[0].due)
        assertEquals(true, pills[0].timed)
    }

    /** Taken off the queue (TranscribeService.remove): not new any more, also once saved and read back. */
    @Test
    fun skippedMessagesArentNew() {
        val chat = Chat("מיכל", messages = listOf(ChatMessage(10, "מיכל", "א"), ChatMessage(20, "מיכל", "ב"), ChatMessage(30, "מיכל", "ג")))
        assertEquals(3, chat.unsummarized.size)
        val skipped = Chat.fromJson(chat.copy(skippedTo = 20).toJson())
        assertEquals(listOf(30L), skipped.unsummarized.map { it.time })
        assertEquals(0L, Chat.fromJson(chat.toJson()).skippedTo)
    }

    @Test
    fun noTasks() {
        assertEquals(emptyList<ParsedTask>(), Chats.parseTasks("**In short:** Hi.\n**Reminders:** None").second)
        assertEquals(emptyList<ParsedTask>(), Chats.parseTasks("**בקצרה:** שלום.\n**תזכורות:** אין").second)
        assertEquals("no tasks section" to emptyList<ParsedTask>(), Chats.parseTasks("no tasks section"))
    }

    @Test
    fun taskWithoutOwner() {
        assertEquals(listOf(ParsedTask("", "Book the venue")), Chats.parseTasks("**Reminders:**\n1. Book the venue").second)
    }

    @Test
    fun voiceMessages() {
        assertEquals(12, Chats.message(0, "Dana", "🎤 Voice message (0:12)").voice?.seconds)
        assertEquals(75, Chats.message(0, "Dana", "🎤 הודעה קולית (1:15)").voice?.seconds)
        assertNull(Chats.message(0, "Dana", "🎤 הודעה קולית").voice?.seconds)
        assertNull(Chats.message(0, "Dana", "see you at 10:30").voice)
    }

    @Test
    fun summaryInputLines() {
        val day = 24 * 3600_000L
        val chat = Chat(
            "Dana",
            messages = listOf(
                ChatMessage(1_000_000_000_000, "Dana", "Can you send the quote?"),
                ChatMessage(1_000_000_000_000 + 60_000, null, "Sure"),
                ChatMessage(1_000_000_000_000 + day, "Dana", "🎤 Voice message (0:05)", VoiceNote(5, transcript = "Thursday is fine")),
                ChatMessage(1_000_000_000_000 + day + 1, "Dana", "🎤 Voice message (0:03)", VoiceNote(3)),
            ),
        )
        val (header, lines) = Chats.summaryInput(chat, chat.messages, hebrew = false)
        assert(header.startsWith("Message details: WhatsApp messages with Dana, from ")) { header }
        assert(!header.contains("Who Dana is")) { header }
        val (withAbout, _) = Chats.summaryInput(chat, chat.messages, hebrew = false, about = "My accountant")
        assert(withAbout.endsWith("\nWho Dana is: My accountant")) { withAbout }
        assertEquals(6, lines.size)
        assert(lines[0].startsWith("--- ")) { lines[0] }
        assertEquals("Dana: Can you send the quote?", lines[1])
        assertEquals("Me: Sure", lines[2])
        assertEquals("Dana: [voice message] Thursday [2001-09-13] is fine", lines[4])
        assertEquals("Dana: [voice message, not transcribed]", lines[5])
    }

    @Test
    fun longMessagesAreSplit() {
        val text = (1..1000).joinToString(" ") { "word$it" }
        val (_, lines) = Chats.summaryInput(Chat("X", messages = listOf(ChatMessage(0, "X", text))), listOf(ChatMessage(0, "X", text)), false)
        assert(lines.drop(1).all { it.length <= 2000 + 3 }) { lines.map { it.length } }
        assertEquals(text, lines.drop(1).joinToString(" ") { it.removePrefix("X: ") })
    }

    @Test
    fun watermarkIsTheLastSummarizedMessage() {
        val msgs = (1..5).map { ChatMessage(it * 1000L, "Dana", "m$it") }
        val none = Chat("Dana", messages = msgs)
        assertEquals(0L, none.watermark)
        assertEquals(5, none.unsummarized.size)
        val s = ChatSummary("…", "gemma", 0, 1, from = 1000, to = 3000, messages = 3)
        val one = none.copy(summaries = listOf(s))
        assertEquals(3000L, one.watermark)
        assertEquals(listOf("m4", "m5"), one.unsummarized.map { it.text })
        // A later summary of an older period doesn't move it back.
        val older = one.copy(summaries = listOf(s, s.copy(from = 1000, to = 2000)))
        assertEquals(3000L, older.watermark)
    }

    @Test
    fun dateWordsGetTheirDates() {
        val thursday = java.time.LocalDate.parse("2026-10-08")
        assertEquals("עד יום שלישי [2026-10-13] ומחר [2026-10-09] בבוקר", Chats.annotateDates("עד יום שלישי ומחר בבוקר", thursday))
        assertEquals("ביום ה' [2026-10-08 או 2026-10-15], בשבת [2026-10-10], מחרתיים [2026-10-10]", Chats.annotateDates("ביום ה', בשבת, מחרתיים", thursday))
        assertEquals("by Tuesday [2026-10-13], the day after tomorrow [2026-10-10]", Chats.annotateDates("by Tuesday, the day after tomorrow", thursday))
        // Not inside other words, and a weekday named on that day is next week's.
        assertEquals("ממחרת, שבתון", Chats.annotateDates("ממחרת, שבתון", thursday))
        // A day's name on that very day: it, or a week on (Chats.both).
        assertEquals("יום חמישי [2026-10-08 או 2026-10-15]", Chats.annotateDates("יום חמישי", thursday))
    }

    @Test
    fun saturdayOnlyAsADay() {
        val saturday = java.time.LocalDate.parse("2026-10-24")
        // A flyer's "מסיבת סיום שבת" (read for "שכבת ו'") isn't next Saturday, nor are "שבת שלום" or "לשבת" (to sit).
        for (text in listOf("הכנסו לתוך מסיבת סיום שבת! ❤️", "שבת שלום לכולם", "אין איפה לשבת")) assertEquals(text, Chats.annotateDates(text, saturday))
        assertEquals("בשבת [2026-10-24 או 2026-10-31], השבת [2026-10-24 או 2026-10-31], ביום שבת [2026-10-24 או 2026-10-31], עד שבת [2026-10-24 או 2026-10-31], במוצאי שבת [2026-10-24 או 2026-10-31]",
            Chats.annotateDates("בשבת, השבת, ביום שבת, עד שבת, במוצאי שבת", saturday))
        assertEquals("שבת [2026-10-24 או 2026-10-31] בבוקר נפגשים", Chats.annotateDates("שבת בבוקר נפגשים", saturday))
    }

    @Test
    fun shortenedMonths() {
        val day = java.time.LocalDate.parse("2026-10-25")
        // Airbnb's and Google's emails.
        assertEquals("ההזמנה שלך בתאריכים 31 דצמ׳ 2026 [2026-12-31] – 1 ינו׳ 2027 [2027-01-01] אושרה",
            Chats.annotateDates("ההזמנה שלך בתאריכים 31 דצמ׳ 2026 – 1 ינו׳ 2027 אושרה", day))
        assertEquals("יום ה׳, 31 בדצמ׳ 2026 [2026-12-31]", Chats.annotateDates("יום ה׳, 31 בדצמ׳ 2026", day))
        assertEquals("בתאריך 25 באוק׳ [2026-10-25] בשעה 17:21", Chats.annotateDates("בתאריך 25 באוק׳ בשעה 17:21", day))
        assertEquals("עד 3 בפבר' [2027-02-03]", Chats.annotateDates("עד 3 בפבר'", day))
    }

    @Test
    fun aStayIsFromItsFirstDay() {
        val reply = """
            **אירועים:**
            - שהייה בירושלים | 2026-12-31 עד 2027-01-01 | אישור הזמנה
            - שהייה במלון באילת | 12 בנוב' 2026 – 14 בנוב' 2026
            **תזכורות:**
            - אני: להחזיר את הספר | 2026-10-14 עד 2026-10-16
        """.trimIndent()
        val (_, tasks) = Chats.parseTasks(reply, utc)
        assertEquals(at("2026-12-31T09:00:00Z"), tasks[0].due)
        assertEquals(at("2026-11-12T09:00:00Z"), tasks[1].due)
        // A reminder's is still the last: when it's due by.
        assertEquals(at("2026-10-16T09:00:00Z"), tasks[2].due)
    }

    @Test
    fun annotationsAreHiddenFromTheSummary() {
        assertEquals("* עד יום שלישי.", Chats.parseTasks("* עד יום שלישי [2026-10-13].\n**תזכורות:** אין").first)
        assertEquals("* עד סוף השבוע הבא.", Chats.parseTasks("* עד סוף השבוע הבא (2026-10-22).\n**תזכורות:** אין").first)
    }

    @Test
    fun notesAfterTheDate() {
        assertEquals(
            listOf(ParsedTask("אני", "לקנות מתנה לחתונה של דני", at("2026-10-26T09:00:00Z"))),
            Chats.parseTasks("**תזכורות:**\n- אני: לקנות מתנה לחתונה של דני | 2026-10-26 (הערה: שבועיים מהשיחה)", utc).second,
        )
    }

    @Test
    fun weeksAndMonths() {
        val monday = java.time.LocalDate.parse("2026-10-12")
        fun he(text: String) = Chats.annotateDates(text, monday)
        // Hebrew weeks run Sunday to Thursday.
        assertEquals("עד סוף השבוע הבא [2026-10-22]", he("עד סוף השבוע הבא"))
        assertEquals("עד סוף שבוע הבא [2026-10-22]", he("עד סוף שבוע הבא"))
        assertEquals("בשבוע הבא [2026-10-18]", he("בשבוע הבא"))
        assertEquals("עד סוף השבוע [2026-10-15], השבוע [2026-10-15]", he("עד סוף השבוע, השבוע"))
        assertEquals("בעוד שבועיים [2026-10-26], בעוד 3 ימים [2026-10-15]", he("בעוד שבועיים, בעוד 3 ימים"))
        assertEquals("עד סוף החודש [2026-10-31], בחודש הבא [2026-11-01]", he("עד סוף החודש, בחודש הבא"))
        assertEquals("סוף השבוע [2026-10-16]", Chats.annotateDates("סוף השבוע", java.time.LocalDate.parse("2026-10-16")))
        // English weeks run Monday to Friday.
        assertEquals("by end of next week [2026-10-23]", he("by end of next week"))
        assertEquals("next week [2026-10-19], by the end of the week [2026-10-16]", he("next week, by the end of the week"))
        assertEquals("in 3 days [2026-10-15], next month [2026-11-01]", he("in 3 days, next month"))
    }

    @Test
    fun voiceMessageAfterDirectionMark() {
        assertEquals(12, Chats.message(0, "Dana", "\u200E🎤 Voice message (0:12)").voice?.seconds)
    }

    /** With PROMPT_OUT set, writes a sample call's prompt (see writeSamplePrompt). */
    @Test
    fun writeSampleCallPrompt() {
        val out = System.getenv("CALL_PROMPT_OUT") ?: return
        val day = java.time.LocalDate.parse("2026-10-12")
        val header = "פרטי השיחה: שיחת טלפון עם אשתי, 12 אוקטובר 2026 (יום שני 2026-10-12), משך 01:40 דקות. \"אני\" (בעל הטלפון) הוא תומר." +
            System.getenv("ABOUT").orEmpty().let { if (it.isEmpty()) "" else "\nמי זה אשתי: $it" }
        val lines = listOf(
            "אשתי: היי, רציתי להזכיר לך שצריך לחדש את הביטוח של האוטו עד סוף השבוע הבא, הם שלחו הודעה",
            "תומר: אוקיי, אני אטפל בזה. משהו נוסף?",
            "אשתי: כן, אמא שלי מגיעה ביום חמישי בערב, תקנה בדרך פרחים ויין. ותזמין תור לרופא שיניים לנועה, היא מתלוננת כבר שבוע",
            "תומר: סגור. ואת זוכרת שבעוד שבועיים יש את החתונה של דני?",
            // Personal details, for the "לזכור" section.
            "אשתי: כן, צריך לקנות מתנה. אגב, ראיתי היום בזארה צעיף כחול עם פרחים, כזה יפה, אבל יקר מדי. ונמאס לי מסושי",
            "תומר: חמוד. איך בעבודה?",
            "אשתי: מיכל הבוסית שוב לוחצת, אני ממש עייפה מזה. טוב, ביי",
        ).map { Chats.annotateDates(it, day) }
        val (system, user) = Summarizer.callPrompt(header, lines, true, System.getenv("FOCUS").orEmpty(), System.getenv("REMIND").orEmpty())
        java.io.File(out).writeText(org.json.JSONObject().put("system", system).put("user", user).toString())
    }

    @Test
    fun dueDatesAnywhereInTheLine() {
        val (_, tasks) = Chats.parseTasks(
            "**תזכורות:**\n- אני: להגיש חשבוניות עד 2026-10-13 | אין\n- אני: להגיש עד יום שלישי [2026-10-13] | 2026-10-13\n- Me: give the reason 2026-10-14",
            utc,
        )
        assertEquals(
            listOf(
                ParsedTask("אני", "להגיש חשבוניות", at("2026-10-13T09:00:00Z")),
                ParsedTask("אני", "להגיש עד יום שלישי", at("2026-10-13T09:00:00Z")),
                ParsedTask("Me", "give the reason", at("2026-10-14T09:00:00Z")),
            ),
            tasks,
        )
    }

    /** With PROMPT_OUT set, writes the prompt the app would give the model
     *  for a sample chat, to try it with llama.cpp on a computer. */
    @Test
    fun writeSamplePrompt() {
        val out = System.getenv("PROMPT_OUT") ?: return
        val day = { d: String, hm: String -> java.time.LocalDateTime.parse("${d}T$hm").atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
        val y = "יוסי רו\"ח"
        val chat = Chat(
            y,
            messages = listOf(
                ChatMessage(day("2026-10-08", "09:12"), y, "היי, מה שלומך? איך היה בחופש?"),
                ChatMessage(day("2026-10-08", "09:13"), y, "תקשיב, אני צריך ממך את חשבוניות הספקים של ספטמבר עד יום שלישי, אחרת לא אספיק להגיש את הדוח למע\"מ"),
                ChatMessage(
                    day("2026-10-08", "09:20"), y, "🎤 הודעה קולית (0:21)",
                    VoiceNote(21, transcript = "ועוד דבר, המקדמה למס הכנסה של החודש יוצאת 4,350 שקל, צריך לשלם עד ה-15 לחודש. אני אשלח לך את השובר מחר בבוקר"),
                ),
                ChatMessage(day("2026-10-11", "08:40"), y, "שלחתי לך את השובר למייל"),
                ChatMessage(day("2026-10-11", "08:41"), y, "אגב, הבן שלי התחיל ללמוד באוניברסיטה, ממש מתרגש"),
                ChatMessage(day("2026-10-11", "08:45"), y, "ותזכיר לי בפגישה ביום רביעי בעשר לדבר על רכישת הרכב לעסק"),
            ),
        )
        val about = System.getenv("ABOUT").orEmpty()
        val (header, lines) = Chats.summaryInput(chat, chat.messages, hebrew = true, about = about)
        val (system, user) = Summarizer.chatPrompt(header, lines, true, System.getenv("FOCUS").orEmpty(), System.getenv("REMIND").orEmpty())
        java.io.File(out).writeText(org.json.JSONObject().put("system", system).put("user", user).toString())
    }

    /** With INVITE_PROMPT_OUT set, writes the prompt for a birthday invitation
     *  sent as a picture in a parents' group: the party is an event; what
     *  guests are asked to do is mine, what the hosts will do is theirs. */
    @Test
    fun writeInvitationPrompt() {
        val out = System.getenv("INVITE_PROMPT_OUT") ?: return
        val at = { hm: String -> java.time.LocalDateTime.parse("2026-10-12T$hm").atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
        val invitation = "נועה חוגגת 6!\nמוזמנים למסיבת בריכה\nיום שישי, 24 באוקטובר\n10:00-12:30\nבריכת קיבוץ גבעת ברנר\n" +
            "להביא: בגדי ים, מגבת וכובע\nנא לאשר הגעה עד יום רביעי 22.10\n" +
            "מי שיש לו אלרגיות למזון - לעדכן אותנו, ואנחנו נדאג לכיבוד מתאים\nמחכים לכם! אורית ואבי"
        val chat = Chat(
            "הורי כיתה א'", group = true,
            messages = listOf(
                ChatMessage(at("19:02"), "אורית", "📷 תמונה", media = MediaNote("image", text = invitation)),
                ChatMessage(at("19:03"), "אורית", "מקווים לראות את כולם 🥳"),
                ChatMessage(at("19:10"), "שירן", "תודה! נגיע"),
            ),
        )
        val (header, lines) = Chats.summaryInput(chat, chat.messages, hebrew = true)
        val (system, user) = Summarizer.chatPrompt(header, lines, true, "", "")
        java.io.File(out).writeText(org.json.JSONObject().put("system", system).put("user", user).toString())
    }

    /** With SMS_PROMPT_OUT set, writes the prompt for a service's SMS (a
     *  clinic's appointment), to try it with llama.cpp. SMS_TEXT replaces the message. */
    @Test
    fun writeSampleSmsPrompt() {
        val out = System.getenv("SMS_PROMPT_OUT") ?: return
        val t = java.time.LocalDateTime.parse("2026-10-12T09:41").atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val text = System.getenv("SMS_TEXT") ?: ("שלום תומר, נקבע לך תור לד\"ר אורית כהן, רופאת עור, ביום שלישי 20/10 בשעה 10:30 " +
            "במכבי רמת אביב, איינשטיין 40. נא להביא הפניה. לאישור השב 1, לביטול השב 0.")
        val chat = Chat(System.getenv("SMS_FROM") ?: "Maccabi", service = true, messages = listOf(ChatMessage(t, System.getenv("SMS_FROM") ?: "Maccabi", text, sms = true)))
        val (header, lines) = Chats.summaryInput(chat, chat.messages, hebrew = true)
        val (system, user) = Summarizer.chatPrompt(header, lines, true, "", "")
        java.io.File(out).writeText(org.json.JSONObject().put("system", system).put("user", user).toString())
    }

    @Test
    fun eventsAreTheirOwnKind() {
        val reply = """
            **בקצרה:** הזמנה לחתונה.
            **אירועים:**
            - חתונה של נועה ודניאל | 2026-10-26 20:30
            - פגישה: עם יוסי | 2026-10-14
            **תזכורות:**
            - אני: לאשר הגעה | 2026-10-15
        """.trimIndent()
        val (summary, tasks) = Chats.parseTasks(reply, utc)
        assertEquals("**בקצרה:** הזמנה לחתונה.", summary)
        assertEquals(
            listOf(
                ParsedTask("", "חתונה של נועה ודניאל", at("2026-10-26T20:30:00Z"), timed = true, event = true),
                ParsedTask("", "פגישה: עם יוסי", at("2026-10-14T09:00:00Z"), timed = false, event = true),
                ParsedTask("אני", "לאשר הגעה", at("2026-10-15T09:00:00Z")),
            ),
            tasks,
        )
        // Reminded that morning, or the evening before an early one.
        assertEquals(at("2026-10-26T09:00:00Z"), Chats.eventReminder(at("2026-10-26T20:30:00Z"), true, utc))
        assertEquals(at("2026-10-13T20:00:00Z"), Chats.eventReminder(at("2026-10-14T08:00:00Z"), true, utc))
    }

    @Test
    fun personalDetailsAreTheirOwnSection() {
        val reply = """
            **בקצרה:** קניות בדרך הביתה.
            **תזכורות:**
            - אני: לקנות חלב | 2026-10-12
            **לזכור:**
            - ראתה צעיף כחול עם פרחים בזארה [2026-10-12]
            * שירה אוהבת שוקולד מריר
        """.trimIndent()
        val (summary, tasks) = Chats.parseTasks(reply, utc)
        assertEquals("**בקצרה:** קניות בדרך הביתה.", summary)
        assertEquals(listOf(ParsedTask("אני", "לקנות חלב", at("2026-10-12T09:00:00Z"))), tasks)
        assertEquals(listOf("ראתה צעיף כחול עם פרחים בזארה", "שירה אוהבת שוקולד מריר"), Chats.parseNotes(reply))
        assertEquals(emptyList<String>(), Chats.parseNotes("**בקצרה:** שלום.\n**לזכור:** אין"))
        assertEquals(emptyList<String>(), Chats.parseNotes("**In short:** Hi."))
    }

    @Test
    fun weekdayWithItsDateIsLeftAlone() {
        val monday = java.time.LocalDate.parse("2026-10-12")
        // The weekday gets no date of its own; the date gets its year.
        assertEquals("שתתקיים ביום שני, 26 באוקטובר [2026-10-26]", Chats.annotateDates("שתתקיים ביום שני, 26 באוקטובר", monday))
        assertEquals("on Monday 26.10 [2026-10-26]", Chats.annotateDates("on Monday 26.10", monday))
        assertEquals("ביום שני [2026-10-12 או 2026-10-19] בערב", Chats.annotateDates("ביום שני בערב", monday))
    }

    @Test
    fun picturesAndDocuments() {
        assertEquals(MediaNote("image"), Chats.message(0, "אמא", "📷 תמונה").media)
        assertEquals(MediaNote("image", "ההזמנה של נועה"), Chats.message(0, "אמא", "\u200E📷 ההזמנה של נועה").media)
        assertEquals(MediaNote("document", "invite.pdf"), Chats.message(0, "אמא", "📄 invite.pdf (2 pages)").media)
        assertNull(Chats.message(0, "אמא", "שלום").media)
    }
}

class NothingTest {
    @Test
    fun theModelSayingThereIsNothingIsNoReminder() {
        val reply = """
            **בקצרה:** דיברנו על השבוע.
            **אירועים:** "אין"
            **תזכורות:**
            - אני: אין
            - "אין"
            - אין תזכורות.
            - —
            - אני: אין לשכוח להביא חלב
            **לזכור:** אין פרטים חדשים
        """.trimIndent()
        val tasks = Chats.parseTasks(reply).second
        assertEquals(listOf("אין לשכוח להביא חלב"), tasks.map { it.what })
        assertEquals(emptyList<String>(), Chats.parseNotes(reply))
        assert(!Chats.isNothing("אין חלב בבית"))
        assert(Chats.isNothing("None."))
        assert(Chats.isNothing("No new reminders"))
    }

    /** As saved from calls and chats on 13–14.10.2026, each a reminder or a detail, and notified. */
    @Test
    fun saidInASentenceOfItsOwn() {
        listOf(
            "אין אירועים שנקבעו בשיחה", "אין אירועים מתוכננים", "אין תזכורות פעילות", "אין תזכורות פעוליות מתוך ההודעות",
            "אין פרטים נוספים על אנשים או דברים ששווה לזכור.", "אין פרטים אישיים או רעיונות שצריך לזכור.",
            "אין מידע משמעותי או ממוקד להוצאה או פעולה.", "לא נקבעו אירועים", "לא הוזכרו תזכורות בשיחה", "No events were set",
        ).forEach { assert(Chats.isNothing(it)) { it } }
        // Real ones that start the same way.
        listOf("אין לשכוח להביא חלב", "אין להגיע לפני 10:00", "לא לשכוח את האירוע של דנה", "לבדוק אם יש אירועים בשבוע הבא")
            .forEach { assert(!Chats.isNothing(it)) { it } }
    }

    /** One of them, or nothing at all to do, as the model also puts it. */
    @Test
    fun nothingToDo() {
        listOf(
            "אין תזכורת", "אין תזכורת חדשה מהשיחה.", "אין משימה", "לא נדרשת פעולה", "לא נדרשת ממני פעולה", "אין פעולה נדרשת",
            "אין צורך לעשות דבר", "אין צורך בפעולה", "אין שום דבר שדורש את תשומת ליבך", "אין לך משימות", "אין לך שום דבר לעשות",
            "אין מה לעשות", "אין משהו מיוחד", "לא נקבעה תזכורת",
        ).forEach { assert(Chats.isNothing(it)) { it } }
        listOf("אין חלב בבית, לקנות בדרך", "לא לשכוח לקנות מתנה", "אין להשאיר את הדלת פתוחה", "לבדוק אם יש צורך במתורגמן")
            .forEach { assert(!Chats.isNothing(it)) { it } }
        // In a reply: the reminder stays, "אין תזכורת" doesn't.
        val reply = "**בקצרה:** קצר.\n**תזכורות:**\n- אני: אין תזכורת\n- אני: לא נדרשת פעולה\n- אני: לקנות חלב בדרך"
        assertEquals(listOf("לקנות חלב בדרך"), Chats.parseTasks(reply).second.map { it.what })
    }

    /** As the prompt asks now, "0"; and misspelled, as saved on the phone on 14.10.2026 ("אין תזכירות"). */
    @Test
    fun zeroAndMisspelled() {
        listOf("0", "\"0\"", "0.", "0 תזכורות", "אין תזכירות", "אין תזכירות.", "אין תיזכורות").forEach { assert(Chats.isNothing(it)) { it } }
        listOf("0 ש\"ח לשלם עד ראשון", "לשלם 0 ש\"ח").forEach { assert(!Chats.isNothing(it)) { it } }
        val reply = """
            **בקצרה:** דיברנו על השבוע.
            **אירועים:** 0
            **תזכורות:**
            0
            **לזכור:**
            - 0
            **ביטולים ושינויים:** 0
        """.trimIndent()
        assertEquals(emptyList<String>(), Chats.parseTasks(reply).second.map { it.what })
        assertEquals(emptyList<String>(), Chats.parseNotes(reply))
    }
}

/** A chat's file name fits a file system's 255 bytes, however long its name (Chats.fileName). */
class FileNameTest {
    @Test
    fun aLongGroupNameFits() {
        val group = "הורים | קבוצת מתחילות - יום א | אוניברסיטת תל אביב | קווין בי"
        val name = Chats.fileName(group)
        assert(name.toByteArray().size + ".tmp".length <= 255) { name }
        assert(name.endsWith(".json") && '~' in name)
        // Another long name: another file.
        assert(Chats.fileName("$group 2") != name)
        // A short one is as before.
        assertEquals("%D7%97%D7%99%D7%99%D7%9D+%D7%A9%D7%9C%D7%99.json", Chats.fileName("חיים שלי"))
    }
}
