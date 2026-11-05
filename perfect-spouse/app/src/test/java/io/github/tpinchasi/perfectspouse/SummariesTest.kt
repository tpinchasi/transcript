package io.github.tpinchasi.perfectspouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A summary that says nothing gets no notification (TranscribeService.notifySummary). */
class SummariesTest {
    @Test
    fun saysNothing() {
        for (s in listOf(
            "אין",
            "\"אין\".",
            "**בקצרה:** אין\n**עיקרי הדברים:**\n- אין",
            // As it came on the phone, for a chat with only a picture.
            "**בקצרה:** לא התקבלו הודעות טקסט או קוליות משמעותיות מהאשתי בתקופה שצוינה.",
            "**בקצרה:** לא נאמר דבר חשוב.\n**עיקרי הדברים:** אין",
            "אין הודעות חדשות. אין מה לסכם.",
            "**In short:** No meaningful messages were received.",
            "",
        )) assertTrue(s, Summaries.saysNothing(s))
    }

    @Test
    fun saysSomething() {
        for (s in listOf(
            "**בקצרה:** דנה ביקשה לקנות חלב בדרך.",
            "**בקצרה:** לא התקבלו הודעות משמעותיות. דנה שלחה תמונה של הצעיף שראתה.",
            "**בקצרה:** לא היו בעיות בפגישה עם הבנק.",
            "**בקצרה:** לא ברור מה דנה רצתה לגבי שישי.",
            "**בקצרה:** אין חלב בבית, ודנה מבקשת לקנות.",
            "**בקצרה:** קצר.\n**עיקרי הדברים:**\n- נפגשים בשישי בשמונה",
        )) assertFalse(s, Summaries.saysNothing(s))
    }
}

/** An invitation in a picture: its date, written with the month's name, and
 *  what to do for the party, reminded with it. */
class InvitationTest {
    private val sunday = java.time.LocalDate.parse("2026-10-12")
    private val utc = java.time.ZoneOffset.UTC

    @Test
    fun monthNamesGetTheirDate() {
        assertTrue(Chats.annotateDates("יום שישי, 24 באוקטובר 10:00", sunday).contains("24 באוקטובר [2026-10-24]"))
        assertTrue(Chats.annotateDates("עד ה-3 לנובמבר", sunday).contains("3 לנובמבר [2026-11-03]"))
        assertTrue(Chats.annotateDates("5 בינואר", sunday).contains("[2027-01-05]"))
        assertTrue(Chats.annotateDates("Party on October 24th, 2026", sunday).contains("October 24th, 2026 [2026-10-24]"))
        assertTrue(Chats.annotateDates("RSVP by 22 Oct", sunday).contains("22 Oct [2026-10-22]"))
        // A weekday with its date says which day it is: not annotated twice.
        assertFalse(Chats.annotateDates("יום שישי, 24 באוקטובר", sunday).contains("יום שישי ["))
    }

    @Test
    fun whatToDoForThePartyComesWithIt() {
        val (_, parsed) = Chats.parseTasks(
            "**אירועים:**\n- יום ההולדת של נועה, בריכת גבעת ברנר | 2026-10-24 10:00\n" +
                "**תזכורות:**\n- אני: להביא בגדי ים ליום ההולדת של נועה | 2026-10-24 10:00\n- אני: לאשר הגעה ליום ההולדת של נועה | 2026-10-22",
            utc,
        )
        val tasks = Chats.forEvents(parsed)
        val party = java.time.Instant.parse("2026-10-24T10:00:00Z").toEpochMilli()
        val swimsuits = tasks.single { it.what.startsWith("להביא") }
        // A 10:00 party: the evening before, with the party's own reminder.
        assertTrue(swimsuits.due == Chats.eventReminder(party, true) && swimsuits.due != party)
        assertTrue(tasks.single { it.what.startsWith("לאשר") }.due == java.time.Instant.parse("2026-10-22T09:00:00Z").toEpochMilli())
    }
}

class EventTimeTest {
    @Test
    fun timeAfterAComma() {
        // As Gemma wrote an invitation's party: the 10:00 isn't lost.
        val (_, tasks) = Chats.parseTasks("**אירועים:**\n- מסיבת יום הולדת של נועה | יום שישי, 2026-10-24, 10:00-12:30", java.time.ZoneOffset.UTC)
        val party = tasks.single()
        assertTrue(party.timed && party.due == java.time.Instant.parse("2026-10-24T10:00:00Z").toEpochMilli())
    }
}

/** Short videos: their sound and middle frame go into the summary. */
class VideoTest {
    @Test
    fun fromANotification() {
        assertTrue(Chats.message(0, "דנה", "🎥 Video").media == MediaNote("video"))
        assertTrue(Chats.message(0, "דנה", "🎥 סרטון").media == MediaNote("video"))
        assertTrue(Chats.message(0, "דנה", "🎥 ככה נראה הבית").media == MediaNote("video", "ככה נראה הבית"))
    }

    @Test
    fun whatTheSummarySees() {
        val t = java.time.LocalDateTime.parse("2026-10-12T19:00").atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val watched = ChatMessage(t, "דנה", "🎥 סרטון", media = MediaNote("video", "הבית החדש", file = "v.mp4", text = "סלון גדול עם חלון", speech = "תראו איזה יופי, עוברים בשבוע הבא"))
        val silent = ChatMessage(t + 1, "דנה", "🎥 סרטון", media = MediaNote("video", file = "w.mp4", text = "ים", speech = ""))
        val notYet = ChatMessage(t + 2, "דנה", "🎥 סרטון", media = MediaNote("video"))
        val (_, lines) = Chats.summaryInput(Chat("דנה"), listOf(watched, silent, notYet), hebrew = true)
        assertTrue(lines.any { it.startsWith("דנה: [סרטון: הבית החדש] נשמע בו: תראו איזה יופי, עוברים בשבוע הבא") && it.contains("רואים בו: סלון גדול עם חלון") })
        assertTrue(lines.any { it == "דנה: [סרטון] רואים בו: ים" })
        assertTrue(lines.any { it == "דנה: [סרטון, לא נצפה]" })
    }

    @Test
    fun keptWithWhatWasHeard() {
        val m = ChatMessage(1, "דנה", "🎥 סרטון", media = MediaNote("video", file = "v.mp4", speech = "שלום"))
        assertTrue(Chat.fromJson(Chat("דנה", messages = listOf(m)).toJson()).messages.single() == m)
    }
}

/** "מה להראות לך": a busy group's summaries only when they bring the user something. */
class ShowTest {
    private val summary = ChatSummary("**בקצרה:** דיברו על הטיול.", "", 0, 1, 0, 1, 3)

    @Test
    fun onlyWhatConcernsMe() {
        val nothingForMe = People.Entry.Messages("הורי כיתה א'", summary, newTasks = 0, forMe = 0)
        val anEvent = People.Entry.Messages("הורי כיתה א'", summary, newTasks = 0, forMe = 1)
        assertTrue(People.shown(nothingForMe, ContactProfile.Show.ALL))
        assertFalse(People.shown(nothingForMe, ContactProfile.Show.MINE))
        assertTrue(People.shown(anEvent, ContactProfile.Show.MINE))
        assertTrue(People.shown(nothingForMe, ContactProfile.Show.SUMMARIES))
    }
}

/** A person's page keeps a week (Chats.pruned). */
class HistoryTest {
    private val day = 24 * 3600_000L
    private val now = 100 * day
    private val cutoff = now - 7 * day

    @Test
    fun aWeekIsKept() {
        val old = ChatMessage(now - 10 * day, "דנה", "תקנה חלב")
        val oldUnsummarized = ChatMessage(now - 9 * day, "דנה", "עוד לא סוכם")
        val ancient = ChatMessage(now - 20 * day, "דנה", "סוכם לפני מזמן? לא")
        val recent = ChatMessage(now - 2 * day, "דנה", "מה שלומך")
        val chat = Chat(
            "דנה",
            messages = listOf(ancient, old, oldUnsummarized, recent),
            summaries = listOf(
                ChatSummary("ישן", "", 0, 1, old.time, old.time, 1),
                ChatSummary("חדש", "", 0, 1, recent.time, recent.time, 1),
            ),
            tasks = listOf(
                ChatTask("אני", "לקנות חלב", old.time, old.time, id = 1),                // open: stays
                ChatTask("אני", "לשלם", old.time, old.time, done = true, id = 2),        // done, said long ago: goes
                ChatTask("אני", "להתקשר", recent.time, recent.time, done = true, id = 3), // done this week: stays
            ),
            notes = listOf(PersonNote("אוהבת פרחים", old.time)),
        )
        val kept = Chats.pruned(chat, cutoff)!!
        // Summarized and old: gone; not summarized yet: waits a while; long left: gone.
        assertTrue(kept.messages == listOf(oldUnsummarized, recent))
        assertTrue(kept.summaries.map { it.text } == listOf("חדש"))
        assertTrue(kept.tasks.map { it.id } == listOf(1L, 3L))
        assertTrue(kept.notes == chat.notes)
        assertTrue(Chats.pruned(kept, cutoff) == null)
    }
}

/** "לסכם מחדש" (Chats.redone): a period's messages again, its summaries to be written again. */
class RedoTest {
    private val before = ChatMessage(100, "נועה", "שלום")
    private val video = ChatMessage(200, "נועה", "🎥 סרטון: מהטיול", linked = true)  // saved before videos were watched
    private val voice = ChatMessage(300, "נועה", "🎤 הודעה קולית (0:05)", VoiceNote(5, source = "whatsapp:a", file = "a.opus", transcript = "נתראה מחר"), linked = true)
    private val chat = Chat(
        "ד3", group = true, messages = listOf(before, video, voice),
        summaries = listOf(ChatSummary("ישן", "", 0, 1, 50, 100, 1), ChatSummary("היום", "", 0, 1, 200, 300, 2)),
    )

    @Test
    fun askedAgainOfWhatsApp() {
        val again = ChatMessage(200, "נועה", "🎥 סרטון (0:08): מהטיול", media = MediaNote("video", "מהטיול", source = "whatsapp:v"), linked = true, history = true)
        val voiceAgain = voice.copy(voice = VoiceNote(5, source = "whatsapp:a"), history = true)
        val redone = Chats.redone(chat, 150, 400, listOf(again, voiceAgain))
        // The video comes back with what it takes to fetch it; what was heard stays.
        assertTrue(redone.messages.map { it.text } == listOf("שלום", "🎥 סרטון (0:08): מהטיול", "🎤 הודעה קולית (0:05)"))
        assertTrue(redone.messages[1].media?.source == "whatsapp:v")
        assertTrue(redone.messages[2].voice?.transcript == "נתראה מחר")
        // Today's summary goes, to be written again; the one before stays.
        assertTrue(redone.summaries.map { it.text } == listOf("ישן"))
    }

    /** As on 30.10.2026: a job of the chat once taken off the queue (skippedTo) left a week asked
     *  for again to its last 5 messages, or none. Asked for again, the whole period is summarized. */
    @Test
    fun aJobTakenOffBeforeDoesntCutItShort() {
        val skipped = chat.copy(skippedTo = 250)
        val redone = Chats.redone(skipped, 150, 400, null)
        assertTrue(redone.skippedTo == 149L)
        assertTrue(redone.unsummarized.map { it.time } == listOf(200L, 300L))
        // Before the period, what was taken off stays taken off.
        assertTrue(Chats.redone(chat.copy(skippedTo = 120), 150, 400, null).skippedTo == 120L)
    }

    @Test
    fun fromNotificationsTheTextSaysWhatItIs() {
        val notified = Chat("ד3", messages = listOf(ChatMessage(200, "נועה", "🎥 Video")), summaries = listOf(ChatSummary("היום", "", 0, 1, 200, 200, 1)))
        val redone = Chats.redone(notified, 150, 400, null)
        assertTrue(redone.messages.single().media == MediaNote("video"))
        assertTrue(redone.summaries.isEmpty())
    }

    /** As on 14.10.2026: a week asked of WhatsApp came without its last nine messages, a video among them. */
    @Test
    fun whatWhatsAppDidntSendStays() {
        val min = 60_000L
        val early = ChatMessage(10 * min, "חיים שלי", "תרשום לי מה", linked = true, history = true)
        val video = ChatMessage(60 * min, "חיים שלי", "🎥 סרטון (0:07): Save the date 20/11✨️", linked = true,
            media = MediaNote("video", "Save the date 20/11✨️", file = "v.mp4", text = "ליל הולדת של איתמר ותום"))
        val late = ChatMessage(90 * min, null, "בהצלחה", linked = true)
        val c = Chat("חיים שלי", messages = listOf(early, video, late))
        val redone = Chats.redone(c, 0, 100 * min, listOf(early, late.copy(history = true)))
        assertTrue(redone.messages.map { it.text } == listOf(early.text, video.text, late.text))
        assertTrue(redone.messages[1].media?.text == "ליל הולדת של איתמר ותום")
    }

    @Test
    fun aNotificationsWordsAreWhatsAppsAgain() {
        val notified = ChatMessage(60_000, "נועה", "🎥 Video", media = MediaNote("video"))
        val again = ChatMessage(70_000, "נועה", "🎥 סרטון (0:08): מהטיול", media = MediaNote("video", "מהטיול", source = "whatsapp:v"), linked = true, history = true)
        val redone = Chats.redone(Chat("ד3", messages = listOf(notified)), 0, 100_000, listOf(again))
        assertTrue(redone.messages == listOf(again))
    }

    @Test
    fun itsRemindersAndDetailsAreWrittenAgain() {
        val c = chat.copy(
            tasks = listOf(
                ChatTask("", "Noa's birthday party at the pool", 200, 300, at = 5_000, due = 5_000),  // from today's summary, in English
                ChatTask("אני", "לאשר הגעה", 200, 300, done = true),
                ChatTask("", "לקנות מתנה", 250, 250, source = Reminders.MANUAL),
                ChatTask("אני", "להתקשר לגן", 250, 250, source = "call:x"),
                ChatTask("אני", "להחזיר את הספר", 50, 100),  // from the summary before
            ),
            notes = listOf(PersonNote("loves pools", 300), PersonNote("אוהבת שוקולד", 100), PersonNote("עברה דירה", 250, "call:x")),
        )
        val redone = Chats.redone(c, 150, 400, null)
        assertTrue(redone.tasks.map { it.what } == listOf("לאשר הגעה", "לקנות מתנה", "להתקשר לגן", "להחזיר את הספר"))
        assertTrue(redone.notes.map { it.text } == listOf("אוהבת שוקולד", "עברה דירה"))
    }
}

/** What's listed to the model as already saved: not what the summary replaces, which it copied word for word. */
class OpenItemsTest {
    private val today = ChatTask("", "Noa's birthday party", 200, 300)
    private val before = ChatTask("", "להחזיר את הספר", 50, 100)
    private val call = ChatTask("אני", "להתקשר לגן", 250, 250, source = "call:x")
    private val chat = Chat("ד3", tasks = listOf(today, before, call))

    @Test
    fun theSummaryItReplacesIsntListed() {
        assertTrue(Chats.openItems(chat, 0) == listOf(today, before, call))
        // Today's messages summarized again: their reminders are written anew.
        assertTrue(Chats.openItems(chat, 0, source = "", from = 200, to = 300) == listOf(before, call))
        // The call summarized again: its own aren't listed.
        assertTrue(Chats.openItems(chat, 0, source = "call:x") == listOf(today, before))
    }
}

/** Two birthdays in a class group: their dates as the model wrote them, and the place in the notification. */
class BirthdaysTest {
    @Test
    fun datesWrittenAsInTheMessages() {
        val (_, tasks) = Chats.parseTasks(
            "**אירועים:**\n- יום הולדת לאליזה ושי | 16/10 בשעה 17:00\n- יום הולדת לאיילת ב-20 בנובמבר\n" +
                "**תזכורות:**\n- אני: לקנות חלב היום",
            java.time.ZoneOffset.UTC,
        )
        val (first, second, milk) = tasks
        val year = java.time.LocalDate.now(java.time.ZoneOffset.UTC).year
        fun on(d: String) = java.time.Instant.parse(d).toEpochMilli()
        // The same day this year, or next year's if it's months past.
        assertTrue(first.event && first.timed && first.due!! in listOf(on("$year-10-16T17:00:00Z"), on("${year + 1}-10-16T17:00:00Z")))
        assertTrue(second.event && !second.timed && second.due!! in listOf(on("$year-11-20T09:00:00Z"), on("${year + 1}-11-20T09:00:00Z")))
        // Only dates written out: "היום" doesn't become one.
        assertTrue(milk.due == null)
    }

    @Test
    fun theNotificationSaysWhereFromTheSummary() {
        val nov20 = java.time.LocalDate.of(2026, 11, 20).atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val chat = Chat(
            "כיתה ד3 הורים", group = true,
            summaries = listOf(ChatSummary(
                "**בקצרה:** יש שני ימי הולדת.\n**עיקרי הדברים:**\n- אליזה ושי חוגגות ב-16/10.\n- איילת חוגגת ב-20/11 בפארק הירקון, בשעה 17:00.",
                "", 0, 1, 100, 200, 5,
            )),
        )
        val party = ChatTask("", "יום הולדת לאיילת", 120, 180, at = nov20, due = nov20)
        assertTrue(Reminders.details(chat, party) == "איילת חוגגת ב-20/11 בפארק הירקון, בשעה 17:00.")
        assertTrue(Reminders.details(chat, party.copy(at = null, due = null)) == null)
    }
}

/** Saving a summary's reminders and events (Chats.merge): nothing real is lost as a "repeat". */
class MergeTest {
    private val zone = java.time.ZoneId.systemDefault()
    private fun at(d: String) = java.time.LocalDate.parse(d).atTime(17, 0).atZone(zone).toInstant().toEpochMilli()
    private val oct16 = at("2026-10-16")
    private val nov20 = at("2026-11-20")

    @Test
    fun twoBirthdaysAreTwo() {
        val tasks = listOf(ParsedTask("", "יום הולדת", oct16, true, event = true), ParsedTask("", "יום הולדת", nov20, true, event = true))
        val merged = Chats.merge(emptyList(), tasks, "", 100, 200)
        assertTrue(merged.mapNotNull { it.at } == listOf(oct16, nov20))
    }

    @Test
    fun theDatedOneReplacesTheUndated() {
        // Saved before the date was read, from messages before the ones summarized again.
        val undated = ChatTask("", "יום הולדת לאיילת", 50, 150, id = 7)
        val merged = Chats.merge(listOf(undated), listOf(ParsedTask("", "יום הולדת לאיילת", nov20, true, event = true)), "", 100, 200)
        assertTrue(merged.single().at == nov20)
    }

    @Test
    fun aRepeatIsStillOne() {
        val kept = ChatTask("אני", "לקנות חלב", 50, 60, id = 1)
        val merged = Chats.merge(listOf(kept), listOf(ParsedTask("אני", "לקנות חלב")), "", 100, 200)
        assertTrue(merged == listOf(kept))
    }

    /** The same event in other words, from later messages: the saved one stays, taking the new words only if they say more (21.10.2026). */
    @Test
    fun theSameEventSaidAgainIsOne() {
        fun on(d: String) = java.time.LocalDateTime.parse(d).atZone(zone).toInstant().toEpochMilli()
        val friday = on("2026-10-23T11:00")
        val meeting = ChatTask("", "מפגש גיבוש ראשון, כיתה ח'3", 50, 60, id = 1, at = friday, timed = true)
        // A group's family picnic, the same Friday at 11:00: that meeting.
        assertEquals(listOf(meeting), Chats.merge(listOf(meeting), listOf(ParsedTask("", "פיקניק משפחות", friday, timed = true, event = true)), "", 100, 200))
        // Its words and more: the saved one, worded so.
        val party = ChatTask("", "מסיבת סיום", 50, 60, id = 2, at = friday, timed = true)
        val more = Chats.merge(listOf(party), listOf(ParsedTask("", "מסיבת סיום אצל דנה", friday, timed = true, event = true)), "", 100, 200)
        assertEquals(listOf(party.copy(what = "מסיבת סיום אצל דנה")), more)
        // Another time that day: another event.
        assertEquals(2, Chats.merge(listOf(meeting), listOf(ParsedTask("", "פיקניק משפחות", on("2026-10-23T17:00"), timed = true, event = true)), "", 100, 200).size)
        // Without times, the same day: the same if one says all the other does.
        val day = on("2026-10-23T00:00")
        val noa = ChatTask("", "יום הולדת לנועה", 50, 60, id = 3, at = day)
        assertEquals(2, Chats.merge(listOf(noa), listOf(ParsedTask("", "יום הולדת לדני", day, event = true)), "", 100, 200).size)
        assertEquals(listOf(noa), Chats.merge(listOf(noa), listOf(ParsedTask("", "הולדת לנועה", day, event = true)), "", 100, 200))
        // Twice in one summary: once.
        val twice = Chats.merge(
            emptyList(),
            listOf(ParsedTask("", "מפגש גיבוש", friday, timed = true, event = true), ParsedTask("", "פיקניק משפחות", friday, timed = true, event = true)),
            "", 100, 200,
        )
        assertEquals(listOf("מפגש גיבוש"), twice.map { it.what })
    }
}

/** Cancellations and changes: what's saved, numbered for the model, and what it says of it. */
class ChangesTest {
    private val zone = java.time.ZoneId.systemDefault()
    private fun at(d: String, hm: String = "17:00") = java.time.LocalDateTime.parse("${d}T$hm").atZone(zone).toInstant().toEpochMilli()
    private val party = ChatTask("", "יום הולדת לאליזה ושי", 1, 2, due = Chats.eventReminder(at("2026-10-16"), true), id = 1, at = at("2026-10-16"), timed = true)
    private val doctor = ChatTask("", "תור לד״ר כהן", 1, 2, due = Chats.eventReminder(at("2026-10-20", "10:30"), true), id = 2, at = at("2026-10-20", "10:30"), timed = true)
    private val open = listOf(party, doctor)

    @Test
    fun cancelledAndMoved() {
        val reply = "**בקצרה:** עדכונים.\n**אירועים:** אין\n**תזכורות:** אין\n**ביטולים ושינויים:**\n- זז: 1 | 2026-10-18 17:00\n- בוטל: 2\n- בוטל: 7\n**לזכור:** אין"
        val changes = Chats.parseChanges(reply, open)
        assertTrue(changes.size == 2)
        assertTrue(changes[0].task == party && !changes[0].cancelled && changes[0].at == at("2026-10-18") && changes[0].timed)
        assertTrue(changes[1].task == doctor && changes[1].cancelled)
        // The section isn't reminders, nor part of the summary.
        val (summary, tasks) = Chats.parseTasks(reply)
        assertTrue(tasks.isEmpty() && summary == "**בקצרה:** עדכונים.")
        // Moved to the same time, or nothing to change: no change.
        assertTrue(Chats.parseChanges("**ביטולים ושינויים:**\n- זז: 1 | 2026-10-16 17:00", open).isEmpty())
        assertTrue(Chats.parseChanges("**ביטולים ושינויים:** אין", open).isEmpty())
    }

    @Test
    fun underAnotherHeading() {
        // "- בוטל: 1" among the reminders (the Mac's Gemma, a conversation going on): a change, not a reminder.
        val reply = "**בקצרה:** היא כבר קנתה.\n**אירועים:**\n- תור לד״ר כהן | 2026-10-20 10:30\n**תזכורות:**\n- בוטל: 1"
        val changes = Chats.parseChanges(reply, open)
        assertTrue(changes.size == 1 && changes[0].task == party && changes[0].cancelled)
        assertTrue(Chats.parseTasks(reply).second.none { it.who == "בוטל" })
        // Only a whole line just so: not a sentence that begins so.
        assertTrue(Chats.parseChanges("**תזכורות:**\n- בוטל: 1 בגלל מזג האוויר", open).isEmpty())
    }

    @Test
    fun listedAgainAtAnotherTime() {
        // Saved from the earlier part (messages 1 to 2); the new ones begin at 3.
        val parsed = listOf(
            ParsedTask("", "יום הולדת לאליזה ושי", at("2026-10-16", "20:00"), timed = true, event = true),
            ParsedTask("", "תור לד״ר כהן", at("2026-10-22", "10:30"), timed = true, event = true),
        )
        // The new hour said: moved; the new day not said: not.
        val changes = SavedChanges.relisted(parsed, open, since = 1, until = 3, said = "מיכל: המסיבה זזה ל-20:00", zone = zone)
        assertTrue(changes.size == 1 && changes[0].task == party && changes[0].at == at("2026-10-16", "20:00") && changes[0].timed)
        // The new day said, as summaryInput writes it in.
        assertEquals(doctor, SavedChanges.relisted(parsed, open, 1, 3, "התור עבר ליום חמישי [2026-10-22]", zone).single().task)
        // At its own time; or saved from other messages than the earlier part's: not.
        val same = ParsedTask("", "תור לד״ר כהן", at("2026-10-20", "10:30"), timed = true, event = true)
        assertTrue(SavedChanges.relisted(listOf(same), open, 1, 3, "10:30", zone).isEmpty())
        assertTrue(SavedChanges.relisted(parsed, open, since = 5, until = 9, said = "ל-20:00 [2026-10-22]", zone = zone).isEmpty())
        // In fewer words, the changes section left out: moved, and not made again.
        val fewer = ParsedTask("", "יום הולדת לאליזה", at("2026-10-16", "20:00"), timed = true, event = true)
        val moved = SavedChanges.relisted(listOf(fewer), open, 1, 3, "המסיבה זזה ל-20:00", zone)
        assertEquals(party, moved.single().task)
        assertTrue(Chats.withoutChanged(listOf(fewer), moved).isEmpty())
        // An hour inside another number isn't it.
        assertTrue(SavedChanges.relisted(parsed.take(1), open, 1, 3, "120:00 או 20:30", zone).isEmpty())
    }

    @Test
    fun cancelledInOtherWords() {
        class Answers(val p: Float) : Misheard.Asker {
            override fun ask(system: String, user: String, maxTokens: Int) = ""
            override fun yes(system: String, user: String) = p
        }
        val changes = listOf(Change(party, cancelled = true), Change(doctor, cancelled = false, at = at("2026-10-21", "10:30"), timed = true))
        // Said with a cancel word: as before, not asked.
        assertEquals(changes, SavedChanges.backed(Answers(0f), changes, "המסיבה בוטלה"))
        // In other words: asked; a move isn't.
        assertEquals(changes, SavedChanges.backed(Answers(0.9f), changes, "עזוב, כבר קניתי"))
        assertEquals(changes.drop(1), SavedChanges.backed(Answers(0.1f), changes, "עזוב, כבר קניתי"))
    }

    @Test
    fun appliedWithTheirAlarms() {
        val changes = listOf(Change(party, cancelled = false, at = at("2026-10-18"), timed = true), Change(doctor, cancelled = true))
        val (moved, cancelled) = Chats.changed(open, changes)
        assertTrue(moved.id == 1L && moved.at == at("2026-10-18") && moved.due == Chats.eventReminder(at("2026-10-18"), true) && !moved.done)
        // Not deleted: done, struck through in the done list, "לא מתקיים".
        assertTrue(cancelled.id == 2L && cancelled.done && cancelled.cancelled)
        // Kept as such.
        assertTrue(Chat.fromJson(Chat("מכבי", tasks = listOf(cancelled)).toJson()).tasks.single().cancelled)
    }

    @Test
    fun aCancellationOnlyIfTheMessagesSayIt() {
        assertTrue(Chats.saysCancelled(listOf(ChatMessage(1, "מכבי", "התור שלך לד״ר כהן ב-20.10 בוטל", sms = true))))
        assertTrue(Chats.saysCancelled(listOf(ChatMessage(1, "אמא", "🎤", VoiceNote(3, transcript = "המסיבה לא מתקיימת בשישי")))))
        assertFalse(Chats.saysCancelled(listOf(ChatMessage(1, "אמא", "נתראה במסיבה"))))
        assertTrue(Sms.worthReading("התור שלך לד״ר כהן בוטל. לקביעת תור חדש התקשרו"))
    }

    @Test
    fun whatsSavedIsNumberedForTheModel() {
        val chat = Chat("כיתה ד3 הורים", group = true, tasks = open)
        val (header, _) = Chats.summaryInput(chat, listOf(ChatMessage(at("2026-10-14", "09:00"), "רונית", "שינוי")), hebrew = true, open = Chats.openItems(chat, at("2026-10-14", "09:00")))
        assertTrue(header.endsWith("אירועים ותזכורות שכבר נשמרו:\n1. יום הולדת לאליזה ושי | 2026-10-16 17:00\n2. תור לד״ר כהן | 2026-10-20 10:30"))
    }

    /** With CHANGES_PROMPT_OUT set, writes two prompts (a moved birthday, a cancelled appointment) to try with llama.cpp. */
    @Test
    fun writeChangesPrompts() {
        val out = System.getenv("CHANGES_PROMPT_OUT") ?: return
        val t = at("2026-10-14", "09:00")
        val group = Chat("כיתה ד3 הורים", group = true, tasks = listOf(party))
        val moved = listOf(ChatMessage(t, "רונית", "עדכון לגבי היום הולדת של אליזה ושי: עובר ליום ראשון 18/10, באותה שעה ובאותו מקום. מצטערים על השינוי!"))
        val clinic = Chat("מכבי", service = true, tasks = listOf(doctor))
        val cancelled = listOf(ChatMessage(t, "מכבי", "שלום, התור שלך לד״ר כהן בתאריך 20.10 בשעה 10:30 בוטל. לקביעת תור חדש: *3555", sms = true))
        for ((name, chat, messages) in listOf(Triple("moved", group, moved), Triple("cancelled", clinic, cancelled))) {
            val (header, lines) = Chats.summaryInput(chat, messages, true, open = Chats.openItems(chat, t))
            val (system, user) = Summarizer.chatPrompt(header, lines, true, "", "", changes = true)
            java.io.File("$out-$name.json").writeText(org.json.JSONObject().put("system", system).put("user", user).toString())
        }
    }
}

class ChangedNotAgainTest {
    @Test
    fun theCancelledAppointmentDoesntComeBack() {
        // As Gemma answered a clinic's cancellation, twice in three runs.
        val reply = "**אירועים:**\n- תור לד״ר כהן | 2026-10-20 10:30\n**תזכורות:**\n- אני: לקבוע תור חדש לד\"ר כהן\n**ביטולים ושינויים:**\n- בוטל: 1"
        val doctor = ChatTask("", "תור לד״ר כהן", 1, 2, id = 2, at = 5, timed = true)
        val changes = Chats.parseChanges(reply, listOf(doctor))
        val tasks = Chats.withoutChanged(Chats.parseTasks(reply).second, changes)
        assertTrue(tasks.map { it.what } == listOf("לקבוע תור חדש לד\"ר כהן"))
    }
}

class CallChangesTest {
    @Test
    fun aCallSaysItsOff() {
        assertTrue(Chats.saysCancelled("דובר 1: תקשיב, המסיבה של שישי מבוטלת, היא חולה"))
        assertFalse(Chats.saysCancelled("דובר 1: נתראה במסיבה בשישי"))
    }
}

class CallChangesPromptTest {
    /** With CALL_CHANGES_PROMPT_OUT set, writes a call's prompt in which the party is cancelled, to try with llama.cpp. */
    @Test
    fun writeCallChangesPrompt() {
        val out = System.getenv("CALL_CHANGES_PROMPT_OUT") ?: return
        val zone = java.time.ZoneId.systemDefault()
        val at = java.time.LocalDateTime.parse("2026-10-16T17:00").atZone(zone).toInstant().toEpochMilli()
        val party = ChatTask("", "יום הולדת לאליזה ושי", 1, 2, due = Chats.eventReminder(at, true), id = 1, at = at, timed = true)
        val day = java.time.LocalDate.parse("2026-10-14")
        val header = "פרטי השיחה: שיחת טלפון עם אשתי, 14 אוקטובר 2026 (יום רביעי 2026-10-14), משך 00:50 דקות. \"אני\" (בעל הטלפון) הוא תומר."
        val lines = listOf(
            "אשתי: היי, רק רציתי להגיד שהיום הולדת של אליזה ושי ביום שישי מבוטל, אחת מהן חולה.",
            "תומר: חבל. אז לא צריך לקנות מתנה?",
            "אשתי: לא, הם יעשו משהו אחר בהמשך. ותביא לחם בדרך הביתה.",
        ).map { Chats.annotateDates(it, day) }
        val (system, user) = Summarizer.callPrompt(header, lines, true, "", "", listOf(party))
        java.io.File(out).writeText(org.json.JSONObject().put("system", system).put("user", user).toString())
    }
}

/** What I send is background, not my reminders (Chats.withoutSent): as on 13.10.2026, a picture of the app's reminders sent to a wife. */
class SentTest {
    private val picture = "תזכורות\nשלי\nבאחד\nלבד עדכון את מיכל לגי ג'שי, קבוצות\nהורים כיתה 2- צה לה בוטסאפ היום\n9:00\nמחר\n" +
        "לבד מה המשמרת הזה שמתי מתחיל\nהורים כיתה 2- צה לה בוטסאפ היום\nמחר 9:00\nהשבוע\nיום הולדת לאליזה וש\nכיתה 3 הורים בוטסאפ היום\n14:00\n" +
        "ליבוב\nעושה כליל קירשר לפני שבת\nרדי 3 הורים בלב בוטסאפ היום שבת ב-9:00\nבהמשך\nלבד את התור ולבצע ולבצע או שינוי דרך\n" +
        "הקשר אם לא אפשר 25.10\nSMS ב-CLAT 9:00\nאנשים\nתזכורות\nהיום"
    private val messages = listOf(
        ChatMessage(1, null, "📷 התראה רלוונטית 😂", media = MediaNote("image", "התראה רלוונטית 😂", text = picture)),
        ChatMessage(2, "חיים שלי", "מה זה??"),
        ChatMessage(3, "חיים שלי", "איזה גיבוש"),
        ChatMessage(4, null, "תראי מה זה, נתן התראה טובה והתעלם מהקשקשת"),
    )

    @Test
    fun aPictureISentIsNoReminders() {
        // As the model wrote them, in six runs.
        val tasks = listOf(
            ParsedTask("אני", "לעדכן את מיכל לגבי גי ג'שי בקבוצת הורים כיתה 2-צה בבוטסאפ היום"),
            ParsedTask("אני", "להשלים משהו של ליבוב לפני שבת", due = 1),
            ParsedTask("אני", "לבדוק תור ולבצע או שינוי דרך הקשר אם לא אפשר ב-25.10.2026"),
            ParsedTask("אני", "להשלים תזכורות להורים כיתה 3 בבוטסאפ היום"),
            ParsedTask("ליבוב", "לעשות כליל קירשר לפני שבת"),
            ParsedTask("", "יום הולדת לאליזה וש כיתה 3", due = 1, event = true),
            ParsedTask("אני", "לבדוק מה המשמרת של הורים כיתה 2-צה בבוטסאפ"),
        )
        // The reminders go; the event stays (22.10.2026: an invitation I forward is an event),
        // and Dedup finds it the same as the one saved on its day — it's a picture of that list.
        assertEquals(listOf(tasks[5]), Chats.withoutSent(tasks, messages, "תומר פנחסי"))
    }

    @Test
    fun whatTheyAskStays() {
        val chat = listOf(
            ChatMessage(1, "חיים שלי", "תקנה חלב ולחם בדרך הביתה"),
            ChatMessage(2, null, "אקנה חלב ולחם"),
            ChatMessage(3, null, "ותקני את הכרטיסים להצגה"),
        )
        val tasks = listOf(ParsedTask("אני", "לקנות חלב ולחם בדרך הביתה"), ParsedTask("חיים שלי", "לקנות את הכרטיסים להצגה"))
        // Hers, though I asked; mine, though I said it too.
        assertTrue(Chats.withoutSent(tasks, chat, "תומר פנחסי") == tasks)
    }

    @Test
    fun aGroupsRequestToAllIsEveryones() {
        val (_, tasks) = Chats.parseTasks("**תזכורות:**\n- כולנו: לבדוק את פרטי המשמרות\n- כל ההורים: לשלם 50 ש\"ח\n- אני: לענות לשרון")
        assertTrue(tasks.map { it.who } == listOf("כולם", "כולם", "אני"))
        assertTrue(tasks.none { Reminders.isMine(it.who, "תומר פנחסי") && it.who == "כולם" })
    }
}

/** What's for an event goes with it (Chats.eventFor): one notification, and cancelled with it (13.10.2026). */
class EventPartsTest {
    private val zone = java.time.ZoneId.systemDefault()
    /** Written on 14.10.2026; moved to today, as merge drops what's due on a day already gone. */
    private val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse("2026-10-14"), java.time.LocalDate.now(zone))
    private fun at(d: String) = java.time.LocalDateTime.parse(d).plusDays(days).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun anInvitationsSwimsuitsGoWithTheBirthday() {
        val party = at("2026-10-16T14:00")
        val tasks = Chats.merge(
            emptyList(),
            listOf(
                ParsedTask("", "יום הולדת לאליזה ושי", party, timed = true, event = true),
                ParsedTask("אני", "להביא בגדי ים, מגבת ובגדים להחלפה לאירוע יום ההולדת"),
                ParsedTask("כולם", "להביא לבני האירוע בגדי ים ומגבת", at("2026-10-16T09:00")),
                // Before the party: its own.
                ParsedTask("אני", "לאשר הגעה למסיבה", at("2026-10-14T09:00")),
            ),
            "", 100, 200,
        )
        val (event, swim, swimDated, rsvp) = tasks
        assertTrue(swim.of == event.id && swimDated.of == event.id && rsvp.of == null)
        assertTrue(Chats.parts(event, tasks) == listOf(swim, swimDated))
    }

    @Test
    fun aClinicsCancelOrChangeGoesWithTheAppointmentAndIsCancelledWithIt() {
        val tasks = Chats.merge(
            emptyList(),
            listOf(
                ParsedTask("", "תור אצל אוסטרובסקי ולדימיר במרפאת הורוביץ", at("2026-10-25T11:50"), timed = true, event = true),
                ParsedTask("אני", "לבדוק את אפשרות ביטול או שינוי התור דרך הקישור"),
            ),
            "", 100, 100,
        )
        val (visit, change) = tasks
        assertTrue(change.of == visit.id)
        val after = Chats.changed(tasks, listOf(Change(visit, cancelled = true)))
        assertTrue(after.all { it.done && it.cancelled })
    }

    @Test
    fun saidLaterItMustNameItMore() {
        val visit = ChatTask("", "תור אצל אוסטרובסקי ולדימיר", 100, 100, due = 1, id = 1, at = at("2026-10-25T11:50"), timed = true)
        // A word in common, said another time: another appointment.
        val dentist = ChatTask("אני", "לקבוע תור לרופא שיניים", 300, 300, id = 2)
        assertTrue(Chats.eventFor(dentist, listOf(visit, dentist)) == null)
        val again = ChatTask("אני", "להביא הפניה לתור אצל אוסטרובסקי", 300, 300, id = 3)
        assertTrue(Chats.eventFor(again, listOf(visit, again)) == visit)
    }

    @Test
    fun savedBeforeAndLinkedWhenRead() {
        val json = org.json.JSONObject(
            """{"name":"כיתה ד3 הורים","group":true,"messages":[],"summaries":[],"notes":[],"tasks":[
            {"who":"","what":"יום הולדת לאליזה ושי","from":1,"to":2,"done":false,"due":${at("2026-10-16T09:00")},"id":10,"source":"","at":${at("2026-10-16T14:00")},"timed":true},
            {"who":"אני","what":"להביא בגדי ים, מגבת ובגדים להחלפה לאירוע יום ההולדת","from":1,"to":2,"done":false,"due":null,"id":11,"source":"","at":null,"timed":false}]}""",
        )
        val chat = Chat.fromJson(json)
        assertTrue(chat.tasks[1].of == 10L)
        // Saved with the link (or its absence): not worked out again.
        val back = Chat.fromJson(chat.copy(tasks = chat.tasks.map { it.copy(of = null) }).toJson())
        assertTrue(back.tasks[1].of == null)
    }
}

/** Linked when read, as saved on the phone on 13.10.2026: a clinic's leftover with its cancelled appointment; signing up stays its own. */
class EventPartsSavedTest {
    @Test
    fun aCancelledAppointmentsLeftoverIsOffToo() {
        val json = org.json.JSONObject(
            """{"name":"CLALIT","service":true,"messages":[],"summaries":[],"notes":[],"tasks":[
            {"who":"","what":"תור אצל אוסטרובסקי ולדימיר במרפאת הורוביץ","from":1,"to":1,"done":true,"cancelled":true,"due":1792130400000,"id":10,"source":"","at":1792140600000,"timed":true},
            {"who":"אני","what":"לבדוק את התור ולבצע ביטול או שינוי דרך הקישור אם לא אפשר להגיע","from":1,"to":1,"done":false,"due":null,"id":11,"source":"","at":null,"timed":false}]}""",
        )
        val t = Chat.fromJson(json).tasks[1]
        assertTrue(t.of == 10L && t.done && t.cancelled)
    }

    @Test
    fun signingUpIsItsOwn() {
        val workshop = ChatTask("", "סדנת יצירה בגינה הקהילתית ויצמן", 1, 2, due = 1, id = 1, at = 2_000_000_000_000)
        val signUp = ChatTask("אני", "להירשם לסדנת יצירה דרך הקישור המצורף", 1, 2, id = 2)
        val read = ChatTask("אני", "לקרוא את פרטי הסדנה בגינה הקהילתית", 1, 2, id = 3)
        assertTrue(Chats.eventFor(signUp, listOf(workshop, signUp)) == null)
        assertTrue(Chats.eventFor(read, listOf(workshop, read)) == workshop)
    }
}

/** The line under a person's name: a chip stays; the user's own words follow "who are they" as edited (14.10.2026). */
class RelationshipTest {
    @Test
    fun ownWordsFollowTheDescription() {
        val edited = ContactProfile(about = "הכיתה של אריאל הבת שלי", relationship = "הכיתה של זוהר הבן שלי")
        assertTrue(io.github.tpinchasi.perfectspouse.ui.shownRelationship(edited) == "הכיתה של אריאל הבת שלי")
        val wife = ContactProfile(about = "אשתי. עובדת בהייטק", relationship = "אשתי")
        assertTrue(io.github.tpinchasi.perfectspouse.ui.shownRelationship(wife) == "אשתי")
        assertTrue(io.github.tpinchasi.perfectspouse.ui.shownRelationship(ContactProfile(about = "השכנה")) == "")
    }
}

/** A group's task for everyone, with a day: the user's until its day is gone (Reminders.everyones). */
class EveryonesTest {
    private val zone = java.time.ZoneId.systemDefault()
    private val now = java.time.LocalDateTime.parse("2026-11-05T11:00").atZone(zone).toInstant().toEpochMilli()
    private fun at(d: String, hm: String = "09:00") = java.time.LocalDateTime.parse("${d}T$hm").atZone(zone).toInstant().toEpochMilli()
    private fun task(who: String, due: Long?) = ChatTask(who, "להעביר 30 ש״ח לוועד", 1, 2, due = due, id = 1)

    @Test
    fun untilItsDayIsGone() {
        org.junit.Assert.assertTrue(Reminders.everyones(task(Chats.EVERYONE, at("2026-11-08")), now))  // to come
        org.junit.Assert.assertTrue(Reminders.everyones(task(Chats.EVERYONE, at("2026-11-05")), now))  // today, its hour gone: late today
        // Gone: not the user's. 0.9.39 brought every group's old ones up at once, late (5.11.2026).
        org.junit.Assert.assertFalse(Reminders.everyones(task(Chats.EVERYONE, at("2026-11-04", "23:00")), now))
        org.junit.Assert.assertFalse(Reminders.everyones(task(Chats.EVERYONE, null), now))
        org.junit.Assert.assertFalse(Reminders.everyones(task("אמא של יואב", at("2026-11-08")), now))
    }
}
