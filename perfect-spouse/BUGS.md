# Perfect Spouse — bug list (2026-10-14)

Each bug: what was seen, what caused it (from the phone's data), and the fix.
Status: ⬜ open · 🔍 investigating · ✅ fixed

| # | Bug | Status |
|---|-----|--------|
| 1 | "אין אירועים" summaries notify (חיים שלי, כיתה ו׳) | ✅ |
| 2 | A call: what I asked חיים שלי to do was listed as mine | ✅ (one case left, see below) |
| 3 | A doctor's SMS became two notifications: the appointment, and "check the time and change it if needed" | ✅ |
| 4 | שי ואליזה's birthday: the event and "bring bathing suits" were two notifications, not one | ✅ |
| 5 | Tasks in a picture I sent my wife became tasks for me | ✅ |
| 6 | Arabic words in answers | ✅ |
| 7 | A general request in a group notifies me as if it were addressed to me | ✅ |
| 8 | A WhatsApp conversation is summarized 5 minutes after it goes quiet: make it 1 hour | ✅ |
| 9 | ו2's description changed from זוהר to אריאל, but the line under its name still says זוהר | ✅ |
| 10 | A store's ad by SMS was summarized, with a reminder to reply "הסר" | ✅ |
| 11 | After "לסכם מחדש", messages were lost: the תום birthday (חיים שלי), and much of ח3 | ✅ (data restored) |
| 12 | Found on the way: each message of the "קווין בי" parents' group crashed the app | ✅ |
| + | Found on the way: an appointment's date taken from its weekday ("25/10/2026, יום א'" → 18.10) | ✅ |
| + | Found on the way: Android's 16 KB page-size warning | not fixed (see below) |

## 1. "אין אירועים" summaries notify

**Seen:** חיים שלי and כיתה ו׳ each had a summary and a notification saying there are no events. Nothing should have been shown.

**Cause:** asked for an empty section, the model sometimes writes a sentence instead of "אין": "אין אירועים שנקבעו בשיחה", "אין אירועים מתוכננים", "אין תזכורות פעילות", "אין פרטים נוספים על אנשים…". The "אין" check only knew the short forms ("אין", "אין אירועים"), so each was saved as an undated reminder or a detail, and counted as "תזכורת חדשה" in the summary's notification. Found on the phone: 5 such reminders and 3 such details, from 2 chats and 3 calls.

**Fix:** a line that starts with "אין" or "ללא" followed by what a section lists (אירועים, תזכורות, פרטים, מידע…), or "לא נקבעו/הוזכרו/נאמרו…" followed by one, says there's nothing, whatever comes after. Saved ones are dropped when the chat is next opened. "אין לשכוח להביא חלב" and "לבדוק אם יש אירועים" are still reminders. Tested with the 10 lines from the phone.

## 2. A call's requests to the other person listed as mine

**Seen:** in a phone call with חיים שלי, I asked her to do two things; both became my reminders.

**Cause:** the call of 14.10 at 13:13. She said "אני אדבר על זה איתה" (the payment) and "אני אגיע לרציף ואתקשר אליך". Her lines were labelled with her name and mine with my full name, and the model read her "אני" as the phone's owner: "אני: להגיע לרציף ולתקשר לאשתי כשהגעתי".

**Fix:**
- My lines in a call are labelled "אני", as in messages.
- The prompt says "מי" is whoever will do it: "אני" is only the phone's owner, someone who says "I'll do it" is themselves, by name, and what I asked someone to do is theirs.

**Tried** on the Mac, on the prompt the app writes for that call, 6 runs: neither of her items was mine in any run. "להגיע לרציף ולהתקשר" was hers every time; the payment one was hers when listed, and left out in 3. **Left:** "את המפגש האחרון תגידי להם שתעשי פרונטלי" (I asked her to tell the group) still comes out as mine in about 3 of 4 runs, whatever the wording. The 4B model doesn't read the "תגידי" well.

## 3. A doctor's appointment SMS split in two

**Seen:** the appointment, and a second reminder to check the time and change it if needed. The second shouldn't exist. The fix should work for any message, not only this one.

**Cause:** Clalit's SMS of 13.10 says "אם אין באפשרותך להגיע, ביטול או שינוי התור מראש יסייע…". The model made that a reminder of mine on the appointment's day. The rule that a conditional request isn't a reminder was only written for invitations. Clalit's cancellation SMS later cancelled the appointment, but that reminder stayed open. Also, "25/10/2026, יום א'" had both dates written next to it, the 25th and the next Sunday (18.10), and the model sometimes took the 18th.

**Fix, for any message:**
- **Prompt:** "a conditional request, and an option to cancel or change an appointment or event, aren't reminders", now for all messages and calls.
- **Events:** a reminder that's for an event goes with it (bug 4), so if one slips through, it's inside the appointment's notification and cancelled with it. Clalit's leftover is now cancelled with its appointment.
- **Dates:** a weekday right after its date isn't given another date.

**Tried:** with the final wording, no reminder from that SMS in 7 of 7 runs, and the appointment on 25.10 11:50 every time. Before: a reminder in 3 of 3 runs, and 18.10 in 2 of 3.

## 4. An event and what to bring for it, as one notification

**Seen:** an invitation, and a conversation after it, gave two notifications: the birthday's date, and "bring bathing suits". There should be one, the birthday's, with the bathing suits in its details.

**Cause:** reminders and events were saved and notified separately. "להביא בגדי ים…" had its own row, and was counted as "תזכורת חדשה" in the summary's notification. Its first copy was due on the 13th.

**Fix:** a reminder that's for an event is part of it (`Chats.eventFor`). That's one due on the event's day (not before the event's own reminder), or one without a date that names the event (from the same summary: one shared word; said later: two). Signing up, confirming, paying or buying something isn't linked when it has no date, since that's done before the event.
- It's listed in the event's row ("• להביא בגדי ים, מגבת ובגדים להחלפה") and in the event's notification.
- It has no alarm of its own, and isn't counted as a new reminder.
- Cancelling the event cancels it; "מתקיים בכל זאת" brings it back.
- Reminders saved before are linked when the chat is read: the bathing suits are now part of שי ואליזה's birthday.

## 5. Tasks in messages I sent

**Seen:** I sent my wife a picture with tasks for her, and they became my tasks. What I send isn't a task for me: it's context for what the other side answers.

**Cause:** on 13.10 at 20:19, a screenshot of the app's reminders ("התראה רלוונטית 😂") was read, and every line in it became a reminder or event of mine: 7 reminders and an event.

**Fix:**
- **Prompt:** what I wrote or sent, pictures too, isn't a reminder of mine. This alone didn't help: 6 of 6 runs still made them, with three wordings.
- **Code:** `Chats.withoutSent` drops what the model takes from what I sent. That's anything whose words come from a picture or document I sent, and my own reminders whose words come from my messages and not the others'. What I asked someone else to do ("תקני את הכרטיסים") stays theirs. With the replies in the same conversation, all of the model's lines from that screenshot are dropped.

## 6. Arabic in answers

**Seen:** sometimes an answer has Arabic words in it. Answers should be in Hebrew only.

**Cause:** Gemma mixes in Arabic words: "מישהו שشارك פרטים" (כיתה ו׳, 14.10), "מواعד רכבת" (a call, 14.10). An instruction to write only Hebrew didn't stop it: still 2 of 6 runs.

**Fix:**
- **Prompt:** "write in Hebrew only".
- **Engine:** while writing a summary, the model can't choose a token with a letter of another script (Arabic, Cyrillic, Greek, Indic, Thai, CJK…), 89,740 of its 262,144. Hebrew, Latin (names, "WhatsApp"), digits and emoji are unaffected. Reading pictures isn't restricted, since they're copied as written.

**Tried:** no Arabic in 6 of 6 runs of that call, and the other summaries read the same.

## 7. General requests in groups

**Seen:** a request to the whole group notifies me as if it were mine. Only a request addressed to me should; general requests can be a section of their own.

**Cause:** in כיתה ו׳ on 13.10, my wife asked the group "מישהו יודע מה עם המשמרות זהב?", and it became my reminder "לבדוק מה עם המשמרות הזהב".

**Fix:** in a group, a reminder is mine only if it was addressed to me (by name, or in reply to a message of mine). A request or question to the whole group is "כולם" ("כולנו", "כל ההורים" and "המשתתפים" become "כולם"). Those are listed with others' reminders ("של אחרים"), never rung, and don't notify a group set to "רק מה שנוגע אליי". An invitation in a group asks everyone. One sent to me alone asks me.

**Tried:** the group question is everyone's in 5 of 5 runs. In a private chat, an invitation's "נא לאשר הגעה" is still mine, 3 of 3.

## 8. Conversation window

**Seen:** a conversation is summarized 5 minutes after its last message, so one with longer pauses is cut into several summaries. Make it 1 hour.

**Cause:** כיתה ו׳ on 13.10: one conversation (18:40–18:54, with a 6-minute pause) became two summaries.

**Fix:** a chat is summarized after an hour without new messages. One that never goes quiet is summarized 3 hours after its first new message, up from 30 minutes, since that has to be longer than the hour. SMS from services still wait a minute.

## 9. The line under a group's name didn't follow its description

**Seen:** I changed ו2's description from זוהר to אריאל and saved, but the title still says זוהר.

**Cause:** a person or group described in your own words ("במילים שלך") when added has those words saved twice: as the description (`about`, which the summaries use) and as the line under the name (`relationship`). Editing the description changes only `about`. On the phone: ו2's description says "הכיתה של אריאל הבת שלי", its line "הכיתה של זוהר הבן שלי".

**Fix:** the line under the name follows the description when it was written in your own words. A chip ("אשתי", "הבת שלי") stays as chosen. Applies on the person page, the people list and the setup screen, and to ו2 at once, without saving again.

## 10. Ads by SMS summarized

**Seen:** a spam SMS created an action item. An SMS that's a sales campaign shouldn't be summarized.

**Cause:** MoadonHot's SMS of 14.10 (a sale on mattresses, "13-20.10 בלבד", "להסרה, יש להשיב את המילה הסר…") was taken for an appointment. The filter for services' SMS looks for appointment words, and "מועד" matched inside "מועדון" ("הוט מועדון צרכנות"). "20.10" then made it look dated. The summary made "להשיב את המילה הסר…" my reminder.

**Fix:** an SMS from a service that's an ad isn't read at all. An ad is:
- marked "פרסומת", as the law asks of ads by SMS; or
- with a way to unsubscribe ("להסרה", "הסר") and a sales pitch ("הנחה", "10%", "מבצע", "קופון", "הטבה").

A way to unsubscribe alone isn't enough: Clalit's appointment cancellation has "להסרה" too, and is still read. This applies to services not followed, followed ones, and SMS brought in from before. Also, "מועדון" no longer counts as "מועד". Tested with that SMS and Clalit's two.

The MoadonHot summary and its reminder that were already saved stay until removed: swipe the reminder, or stop reading MoadonHot from its page under "שירותים".

## 11. A re-summary lost messages, and the birthday with them

**Seen:** after re-summarizing חיים שלי, the birthday of איתמר ותום (from the short "Save the date 20/11" video) is missing.

**Cause:** the re-summary asked WhatsApp for the week's messages again. WhatsApp sent 34, up to 13.10 10:36, plus one from today, and left out the 9 in between. Those were the video (13.10 17:20), the screenshot and the replies around them, and 3 messages of 14.10. The re-summary took WhatsApp's answer as all there was, and replaced every message saved for that week with it. The 9 messages were deleted, along with the video's and two pictures' files. The birthday event, which a re-summary drops so it can be written again, wasn't written again: the new summary never saw the video.

**Fix:** a re-summary replaces a saved message only with the same message from WhatsApp again: the same text; read from WhatsApp in an earlier version's words, the same time; saved from a notification ("🎥 Video"), the same kind about then. Anything WhatsApp doesn't send again stays as it was. Tested with that week's case.

**ח3 too:** its re-summary lost 15 messages, 13.10 19:33 to 14.10 15:03. Among them were the workshop picture, the bar mitzvah reminder, and the "כיתה ח׳3 נפגשת" picnic invitation (23.10 11:00). The other chats lost nothing.

**Restored**, from the copy of this morning (taken to debug, before the re-summaries), with OK:
- **חיים שלי:** the 9 messages, the video and two pictures, and the event as it was ("יום הולדת של איתמר ותום…", 20.11 16:00). Also removed: the 3 reminders made from the screenshot that were left there as done.
- **ח3:** the 15 messages and the workshop picture. Its events weren't written from them yet: "לסכם מחדש" on ח3 for a week writes them, now without losing anything.

The files from before the restore are kept on the Mac.

## 12. A group with a long name crashed the app

**Seen** in the phone's log: the app crashed at 15:35 and 16:41 on 14.10, as a WhatsApp message came in.

**Cause:** chats are saved as files named after the chat, URL-encoded, and a Hebrew letter takes 6 bytes that way. "הורים | קבוצת מתחילות - יום א | אוניברסיטת תל אביב | קווין בי" came to 292 bytes, over the 255 a file name may have. So the group's file couldn't be written, and none of its messages were saved. The error happened inside the WhatsApp link's callback from Go, where an uncaught exception ends the app.

**Fix:**
- A name too long for a file is shortened, with a hash of the full name to tell it apart. Chats are read by the name inside the file, and shorter names keep their files.
- An error while handling a WhatsApp event is logged, not fatal.

The group's messages from before the fix weren't saved; they can be brought in again from WhatsApp: on the group's page, ⋮ → "להביא הודעות קודמות".

## Found on the way

- **A weekday after its date** ("25/10/2026, יום א'"): see bug 3.
- **Android's 16 KB page-size warning:** Android 16 showed "PageSizeMismatchDialog" while a debuggable build was installed, to read the phone's data. The engine's libraries (llama.cpp, whisper) and the WhatsApp link's Go library are built for 4 KB pages, as they were before. That's fine on this phone, which uses 4 KB pages, and the warning only shows for debuggable builds; the normal build is back on the phone. Phones with 16 KB pages would need them rebuilt for it (a linker flag in CMake and in the Go build). Not done yet.

## Cleaning up what was saved before

Bugs 1 and 4 clean up by themselves when a chat is read. The reminders made by bugs 2, 5 and 7 are still saved. "לסכם מחדש" on חיים שלי and כיתה ו׳, for the last two days, writes them again with the fixes.
