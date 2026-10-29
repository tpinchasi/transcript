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
| 13 | Calls with חיים שלי notified "nothing happened" (14.10, evening) | ✅ (not on the phone yet) |
| 14 | Linking WhatsApp: "לפתוח את וואטסאפ" did nothing, and where the code goes wasn't clear | ✅ (not on the phone yet) |
| 15 | Call recording off: the app should push to turn it on | ✅ (not on the phone yet) |
| 16 | Adding someone with 25 calls kept the phone hot for two hours | ✅ (not on the phone yet) |
| 17 | Adding someone right after linking WhatsApp brought their calls, not their WhatsApp | ✅ (not on the phone yet) |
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

## 13. Call summaries that say nothing happened

**Seen** on 14.10 at 21:12–21:43: seven notifications for calls with חיים שלי. Nothing in them needed attention, and they said so: "השיחה הייתה קצרה מאוד ולא התקיימה שיחה משמעותית", "השיחה הייתה קצרה וכללית, והדובר לא הצליח להעביר את הנושא המרכזי של השיחה", "…התמקדה בבדיקה כללית". Two of them also said "תזכורת חדשה".

**Cause:**
- **Where they came from:** at 20:37 the app on the phone was replaced by the Google Play version (0.1, installed by the Play Store), which started with no data. Catching up on חיים שלי's calls of the past week then transcribed and summarized them again, and each call notified.
- **Why they notified:** five had no reminder. With "הכול" chosen, every summary notified, and "nothing" was only recognized when the model said it in so many words ("אין", "לא התקבלו הודעות…"). A short call's summary describes the call instead, a different way each time.
- **The two "תזכורת חדשה":** with the old data gone, a reminder from an earlier call comes back as new, even one done before. The website one (9:16 that morning) had been ticked off. The Play version can't be read over USB (it isn't debuggable), so the other one is unknown. Two other causes, possible but not seen:
  - A "nothing" line the check didn't know, saved as a reminder. It knew "אין תזכורות", not the singular "אין תזכורת", "אין משימה", "לא נדרשת פעולה" or "אין צורך לעשות דבר".
  - A request for that moment: on the Mac, a 10-second call ("I'm leaving now", "wait for me at the usual place") gave "לחכות לחיים שלי במקום הרגיל" in 1 of 2 runs.

**Fix:**
- **A call notifies only when it brought the user something:** a reminder or an event, or a change to one. The user was on the call, so a summary alone isn't news. It's still in "מה חדש" and on their page. "רק סיכומים" still notifies summaries. Of the seven, five no longer notify.
  - A reminder that goes with an event is told in that event's notification. If the event is from an earlier call or chat, though, that notification has already gone out, so this call's notification counts the reminder. Found on the emulator: a test call's three reminders were all tied to a dinner from an earlier call, and the call sent no notification. Now it says "3 תזכורות חדשות".
- **"Nothing" lines** also cover singulars ("אין תזכורת", "אין משימה"), "לא נדרשת פעולה", "אין צורך לעשות דבר", "אין לך שום דבר לעשות" and "אין מה לעשות". Real reminders that start the same way stay: "אין להשאיר את הדלת פתוחה", "אין חלב בבית, לקנות בדרך". Checked on every reminder and detail saved on the phone (two copies from 14.10): none of the real ones is caught.

**Found on the phone on 15.10, and what was meant:** "אין תזכירות", misspelled, saved as a reminder on חיים שלי's page. The check knew "תזכורות" (and, since bug 1, many sentences around it), not a misspelling of it. So, on the suggestion that a number is less error-prone than words:
- **An empty section is "0"** in the prompt, not "אין". On the Mac (8 calls × 3 runs), 79 of 96 empty sections came back as "0"; the other 17 were "אין …" sentences the check knows. The real reminders came out as before.
- **The check knows "0"**, and any spelling of תזכורת ("תזכירות", "תיזכורות"). The saved "אין תזכירות" goes when the chat is next read.

**Tried, not done:** a prompt line, "arranging the moment (where we meet now, who's leaving, who waits for whom) isn't a reminder; an errand on the way is". On the Mac, over 3 runs each, "לחכות…" was gone and "buy milk and bread on the way" stayed. But in one run of the 4½-minute call of 13:13, it also dropped "להודיע למשתתפות…", so it wasn't added. On the phone, my lines are labelled "אני", and "תחכי לי" is hers, so it shouldn't count as mine anyway.

**Not on the phone yet:** the Play version can only be updated from Play (a new upload), or replaced by `deploy.sh`'s after uninstalling it, which deletes its data.

## 14. Linking WhatsApp

**Seen:** "לפתוח את וואטסאפ" on the code's screen did nothing, and it wasn't clear where in WhatsApp the code goes.

**Cause:** since Android 11, an app sees other apps only if its manifest names them. This one didn't name WhatsApp, so asking for WhatsApp's launch screen came back empty, and the button quietly did nothing. The way to the code was one long line, in words that weren't WhatsApp's.

**Fix:**
- WhatsApp and WhatsApp Business are named in the manifest (`<queries>`). Play allows this without a declaration.
- One button, "להעתיק את הקוד ולפתוח את וואטסאפ". If WhatsApp isn't there, the app says so.
- Numbered steps, in WhatsApp's own Hebrew, read from its strings (version 2.26 on the phone): ⋮ → "מכשירים מקושרים" → "קישור מכשיר", then "קישור באמצעות מספר הטלפון במקום זאת", then paste or type the code. Or tap WhatsApp's notification, "יש להזין קוד כדי לקשר מכשיר חדש", instead of the first two.

**Tried:** the screen on the emulator. Not yet: opening WhatsApp, and a whole linking, on the phone.

## 15. Pushing to turn on call recording

**Seen:** without call recording on, nothing pushes the user to turn it on.

**Cause:** the app assumed it can't know. It only found out when a call of over 90 seconds left no recording, and then said so at most once a week.

**Fix:** Samsung's Phone app keeps the switch in Android's settings, where apps can read it (`record_calls_automatically_on_off`: 1 on your phone).
- **Setup:** the step is done only when it's on, checked on coming back from the Phone app's settings; no "הפעלתי" to tap.
- **Today:** "הקלטת השיחות כבויה — אין שיחות לסכם", with "לתקן". "לא עכשיו" hides it for a day, not a week.
- **During a call:** "השיחה לא מוקלטת", at most once a day, while the call can still be recorded.
- On phones without the switch, as before, but at most once a day.

**Tried** on the emulator (Android 15), with the setting put there: absent, on and off are each read correctly; the setup step and the banner show as above. Not yet on the phone (Android 16).

## 16. Bringing in what was said before heats the phone

**Seen:** adding someone with 25 calls, the phone was scorching hot for two hours.

**Cause:** what's brought in from before was transcribed and summarized like a new call: on 6 cores, one after another without a break.

**Fix:**
- **A month at most:** "היום", "שבוע" or "חודש"; "3 חודשים", "שנה" and "הכול" are gone. Also for importing a chat.
- **Gently:** 2 threads instead of 6, a minute's pause after each call or chat, and waiting while the phone is warm (Android's thermal status, or the battery at 39°C until it's down to 37.5°C), for up to 20 minutes at a time. On your phone the battery is at about 34°C idle and 38°C charging.
- **New things first:** a call or messages that come in meanwhile are done right away, at full speed.
- **The same for** WhatsApp history asked for when adding someone, an imported chat, and what waited for the models to download after setup. Not for "לסכם מחדש", which the user is waiting for.
- The sheet says it: "…ברקע, ולאט — כדי שהטלפון לא יתחמם".

**Tried:** the order of the work, in unit tests. Not yet: a real catch-up on the phone, to see how long it takes and how warm the phone gets.

## 17. WhatsApp's past, asked for too soon after linking

**Seen:** after installing the Play version (14.10, evening), linking WhatsApp and adding חיים שלי with a week back, her calls were brought in but her WhatsApp messages weren't.

**Cause:** WhatsApp gives a chat's history only going back from a message the app knows, and the app learns the chats from what WhatsApp sends a few minutes after linking. Setup adds people right after linking, so her chat wasn't known yet. The sheet then says "לא מצאנו את הצ׳אט בוואטסאפ", "להביא ולסכם" brings only the rest, and nothing asks again. On 15.10 the same sheet, for her, said "הודעות וואטסאפ מהתקופה הזו — נבקש אותן מוואטסאפ": the chat is known now.

**Fix:** read directly but the chat not known yet, the request is kept (`WhatsAppLink.fetchLater`) and made once it is: when WhatsApp sends its chats, or a message of theirs comes. Then it's summarized as usual. The sheet says "…נבקש אותן מוואטסאפ כשהצ׳אט יגיע", and that it can be exported if that doesn't happen. Kept for a week.

**Not tried yet:** this needs a real link, so it can only be tried on the phone, with the new version.

## 18. Linking WhatsApp again fails after disconnecting it

**Seen:** in 0.3 from Play (15.10), after disconnecting WhatsApp, linking again: the number was entered and the app said "לא הצלחנו לקבל קוד מוואטסאפ". The log: `connecting: invalid use of deleted device`.

**Cause:** disconnecting (from the app, or from WhatsApp's Linked devices) makes whatsmeow delete the session, as it should, and everything on it fails from then on. The app kept that same session in memory and used it to link again, so asking for a code failed until the app's process was restarted.

**Fix:** asking for a code starts from a new session, with new keys, when the old one was deleted (`fresh` in `whatsapp/wa.go`; Go test `TestFreshAfterUnlink`).

**Until the new version:** Settings → Apps → EasyLife → "כפה עצירה" (or restarting the phone), then link again.

## 19. New calls and chats waiting behind work from before

**Seen:** 0.4 and 0.5 felt slower on new calls and messages (15.10, evening). On the phone, reading one WhatsApp picture took 303 seconds, 281 of them encoding it; the README has 50 seconds for one.

**Cause:** that picture was work from before (WhatsApp's history, after linking again), which runs on 2 threads (bug 15). Jobs run one at a time and aren't interrupted, so a new call or chat waited until such a job was done, minutes at 2 threads. New work itself had its 6 threads: the app may use cores 0–5 on the S25 Ultra while it works. The 2-thread setting was also global, so a voice reminder during work from before got 2 threads too.

**Fix:** something new (a call, a recording, a chat) hurries the job from before: it goes on at full speed (`TranscribeService.hurry`), checked at each piece of a call, each pass of a summary and each picture. And only the worker's own thread is held back (`Device.gentleThread`); test `DeviceTest`. A picture whose encoding already started still finishes at the speed it started with.

## 20. "Only tell me about…" in the user's words wasn't followed

**Seen:** on הגשש העצל (0.5, 15.10), with "מה חשוב לך לדעת": "רק התראה על שיח אלים" and "על מה להזכיר לך": no notifications. The summary had some of the violent messages, not all, and the invitations became events, with notifications.

**Cause:** "מה חשוב לך לדעת" only steered the summary (a few points), "על מה להזכיר לך" only narrowed reminders, not events, and neither touched notifications: only the "מה להראות לך" choice did, and it had no "only this".

**Fix:** "רק התראה על מה שחשוב לי", chosen by such words too, and "בלי התראות" honoured (README: "Only what you asked to know"). Tried on the emulator: the group's four violent messages, quoted, as one notification; no events, no reminders.

## 21. The permissions overview looked like a checklist

**Seen:** a tester, at "כמה אישורים, ואנחנו מוכנים" in first-run setup (15.10), tried to tick each line, couldn't, and didn't see that "להתחיל" was the way on.

**Cause:** each group had an empty circle beside it, which reads as a checkbox, and the lines did nothing when tapped.

**Fix:** each group has its own icon (a bell, a phone, chats, a battery), and a ✓ only once it's approved. Tapping a line starts the walk-through, as the button does, and the text says that "להתחיל" goes through them one by one.

## 22. A tap beside the voice reminder sheet threw away the recording

**Seen:** recording a voice reminder (0.7, 16.10), a tap anywhere on the screen closed the sheet, and what was said, being written down, was gone.

**Cause:** the sheet closed on any tap beside it, or a swipe down, like any sheet, and closing it cancels the work.

**Fix:** while it records, writes down, reads or shows what it understood, only its own buttons close it ("ביטול", "לשמור"). Writing down has a "ביטול" too now. With nothing to lose (it failed, or there's no microphone access) a tap beside it still closes it.

## 23. A delivery SMS was dropped

**Seen:** an SMS that a delivery arrives today wasn't listed, nor reminded of (16.10). The spam around it wasn't either, as it should be.

**Cause:** a service's SMS was read only if it spoke of an appointment, a payment or a deadline (`Sms.worthReading`); deliveries weren't among them. And once read, the prompt counted no delivery as an event: tried, it was summarized, with nothing in Today.

**Fix:** deliveries are read too: "משלוח", "חבילה", "שליח", "דבר דואר", a locker or a pickup point, with a day or a time; a parcel waiting to be picked up, even without one. The prompt makes a delivery coming that day an event at the start of its hours, and a parcel waiting a reminder to pick it up by its last day. A time of "00:00" from the model is now no time (it wrote that for "עד 13:00"). Tests: `SettingsTest.deliveries`. The SMS itself wasn't seen: the rule was tried on made-up ones (README).

## 24. An 8GB phone lost its home screen during summaries

**Seen:** on a tester's S24 (8GB, 0.8, 16.10), the wallpaper disappeared and the screen went black at times, around summaries. Reproduced on it over USB on 17.10.

**Cause (confirmed 17.10.2026):** llama.cpp copies the summary model's layers into memory of its own: 2.5GB that Android can't drop, on a phone with about 2.4GB available at idle. Loading the model alone, with `llama-bench`, killed 731 processes in 5 minutes. They included the live wallpaper (`com.samsung.android.wallpaper.live`, a process of its own, which didn't come back), the home screen 8 times and the keyboard 18 times. The summary model also stayed loaded 30 seconds after a job, and calls, WhatsApp voice messages and voice reminders loaded the speech model (about 1GB) next to it, which made it worse.

**Fix:**
- On a phone with under 9GB, or under 1.5GB free, the summary model is freed before the speech model loads, in every path (`Pipeline.openWhisper`, `Device.memoryTight`).
- Built 17.10.2026, not yet tried in the app on a phone (ROADMAP.md §8): on such phones, copy only as many layers as fit, up to 28 of the 42 (`Device.layersToCopy`, `LlamaLib.nativeLoadCopying`). With 28 copied, the S24 killed no visible app and read chats twice as fast as with all 42. On every phone, the model stays loaded until available memory falls below 1.5GB, which the app checks itself every 5 seconds (`SummaryModel`).
- Found on the way: "free it when memory runs low" (`TranscribeService.onTrimMemory`, `TRIM_MEMORY_RUNNING_LOW`) never fires on Android 14 and later. Android stopped sending that level, so only the 30-second timer frees the model.

## 25. "לסכם מחדש" of a week gave only its last 5 messages

**Seen:** on the S25 Ultra (0.9.30, 30.10), "לסכם מחדש ← השבוע" on כיתה ד3 הורים, asked again a few times, came out a summary of 5 messages; the week has many more. The last time, nothing was summarized.

**Cause (from the phone's log and the code):**
- The first time failed: "prompt too long: 7264 tokens". A chat went in one pass when its messages alone were under 5,500 tokens (`SINGLE_PASS_TOKENS`). The instructions around them have grown, and with the reply's 1,100 tokens it didn't fit the 8,192 of the context, so it failed instead of being split.
- That failed run had already taken the week's summaries away (`Chats.redo`). They came back only if it was stopped, not if it failed. Once something else was written, they were gone.
- A redo summarizes what no summary covers after the chat's mark (`Chat.watermark`), which includes `skippedTo`: where a job of the chat was once taken off the queue. A redo didn't move it back, so only the messages after it were summarized (5, then none). That's the likely reading of the log; the chat's saved state can't be read from a Play build.

**Fix:**
- A pass has to fit the context with its instructions and the reply; otherwise it's split, and parts are sized to fit (`Summarizer.run`).
- A failed "לסכם מחדש" puts back what it took away (`TranscribeService.chat`, `Chats.undoRedo`).
- A redo moves `skippedTo` back to before its period, and undoing it puts it back (`Chats.redone`, `Chats.redo`, `Chats.undoRedo`). Test: `RedoTest.aJobTakenOffBeforeDoesntCutItShort`.
- Not tried on the phone yet. The week's earlier summaries there are gone; "לסכם מחדש ← השבוע" writes them again once this is installed.

## Found on the way

- **A weekday after its date** ("25/10/2026, יום א'"): see bug 3.
- **Android's 16 KB page-size warning:** Android 16 showed "PageSizeMismatchDialog" while a debuggable build was installed, to read the phone's data. The engine's libraries (llama.cpp, whisper) and the WhatsApp link's Go library are built for 4 KB pages, as they were before. That's fine on this phone, which uses 4 KB pages, and the warning only shows for debuggable builds; the normal build is back on the phone. Phones with 16 KB pages would need them rebuilt for it (a linker flag in CMake and in the Go build). Not done yet.

## Cleaning up what was saved before

Bugs 1 and 4 clean up by themselves when a chat is read. The reminders made by bugs 2, 5 and 7 are still saved. "לסכם מחדש" on חיים שלי and כיתה ו׳, for the last two days, writes them again with the fixes.
