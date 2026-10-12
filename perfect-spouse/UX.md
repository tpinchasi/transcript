# UX review: decisions and status

The app's UX came from a UX architect (an AI agent), in two passes:
1. A review of Call Transcripts' Android UI, and a spec for this app.
2. A review of this app's implementation against that spec.

This file records what was decided, what the reviews found, and what's in
the app. The full Hebrew copy is in the code; the spec's wording was used
as-is.

## Review 1: Call Transcripts, as a consumer app

Problems found, most serious first:
1. **Engine settings and diagnostics are visible.** The user sees model
   pickers, CPU threads, beam search, speaker count, timings and "model
   loaded" notifications.
2. **There's no onboarding, and permissions are spread out.** They're asked
   for in four places, and the 6GB of downloads are buried in Settings.
3. **Everything is organised around recording files, not people.** One
   person's calls and chats live on different screens.
4. **Reminders are buried.** They're inside a contact's WhatsApp page, with
   no "today" view and no snooze or date fix, and others' tasks ring too.
5. **The ☆ "your contacts" toggle is hidden and does too much.** It's
   removable with no confirmation.
6. **The user has to run the jobs:** Transcribe, Summarize, period chips.
7. **Copy is in machine terms:** "Decoding audio…", raw exceptions.
8. **The UI is English**, with guessed text direction, emoji as icons, and
   dynamic colour that changes what the colours mean.

## Decisions (all in the app)

| Topic | Decision |
|---|---|
| Name | **שמתי לב** ("I noticed"), which has no grammatical gender. English name: Perfect Spouse. Tagline: "כל מה שביקשו ממך — נזכיר לך בזמן." |
| Structure | Three tabs, right to left: **היום · תזכורות · אנשים**; Settings is the gear icon. The person is the core object: one timeline of calls and WhatsApp per person. |
| First start | Welcome and privacy, then the download (Wi-Fi only unless the user agrees, with a space check), then name, then people, then permissions grouped by purpose, then Samsung auto-record, then done with an offer to summarize the past week. Every step can be skipped, and setup resumes where it was left. |
| Contacts | The system contact picker. It needs **no READ_CONTACTS permission**, because Android grants access to just the picked contact. |
| "Who is this to you?" | Chips (אשתי, בעלי, אמא, הבת שלי, חבר, מהעבודה…) fill the person's About text, which stops the model giving reminders to the wrong person. |
| Reminders | **Only yours ring**; others' tasks are listed under "של אחרים". Grouped by when they're due. The notification has **בוצע** and **בעוד שעה** buttons. Swipe, snooze, change the date, add to calendar, undo. |
| Exact alarms | `USE_EXACT_ALARM`, granted at install, since the app is sideloaded. This removes a settings step. |
| Technical settings | Removed and fixed in code (see the README table). There's no developer screen. |
| Hebrew | Hebrew everywhere, forced right-to-left and he-IL locale. Gender-neutral wording: infinitive buttons, the app speaks as "we", the user's own answers are first person. Names are bidi-isolated; no prefix letter is attached to a name. |
| Look | A fixed terracotta palette (not dynamic colour) with checked contrast. Rubik is bundled. No letter-spacing, no italics. Icons instead of emoji. The media player stays left to right. |
| Accessibility | 48dp targets. Reminder rows are one TalkBack stop with custom actions. Headings are marked as headings. Content descriptions are in Hebrew. |

## Added beyond the spec: "כדאי לזכור"

This comes from the owner's goal, "track important details from
conversations". Each summary also extracts personal details worth
remembering: likes, wishes and gift ideas, what's on someone's mind, and
important dates. They're kept per person.

The prompt was tested with llama.cpp on the same Gemma file (see the README).

## Review 2: the implementation, and what was done about it

**Fixed:**
- **Auto-record fix was a dead end.** "הפעלתי" now clears the
  "not recorded" flag.
- **Failed downloads never restarted.** They now restart by themselves; the
  wait for Wi-Fi or a network is read from the connection itself.
- **Nothing ran after setup finished.** It now runs.
- **Call states contradicted each other across screens.** There is one
  shared state, failed summaries are remembered, and "לנסות שוב" is offered.
- **Summaries disappeared when a recording was deleted.** Calls are now listed
  from the saved transcripts, and deleting a person removes their transcripts.
- **Navigation:**
  - The "tap to summarize" notification now opens Today.
  - The About editor saves when leaving.
  - Settings saves the name as it's typed.
- **Setup and recording:**
  - The Wi-Fi dialog no longer comes back when the download is already queued.
  - Returning from Android's settings without granting now explains the
    consequence.
  - Recording your voice can be cancelled, and leads to Android's settings
    when the microphone was refused for good.
- **People:** unfollowed people are kept under "לא במעקב", and activity
  counts calls.
- **Gaps in the spec:**
  - Undated reminders show on Today under "חדש".
  - The locale is forced to he-IL.
  - Health notifications cover WhatsApp access and file access.
  - A raw English error was replaced.
  - Notification counts match the cards.
- **Copy:** ungrammatical toggles, slash forms sent to the model, "לפני 1 דק׳",
  a doubled "ב-", the "לזכור" / "להזכיר" clash, and job wording built from
  stage text.
- **Accessibility:**
  - The checkbox is no longer a separate TalkBack stop.
  - Avatars aren't read aloud.
  - The transcript's speaker chips and timestamps are 48dp.
  - Subtitles moved out of the top bar.
  - The recording dialog scrolls.
  - The expander says whether it's open.
  - Swipe actions run once.
- **Banners:** optional ones have "לא עכשיו" (a week).
- **Notes:** de-duplicated across different wordings, none for groups,
  removable everywhere with undo, and can be added by hand.

**Found on the emulator, fixed:**
- A crash on the download step (missing ACCESS_NETWORK_STATE).
- The preparing card was the same pink as the error banner.
- Sheet rows had a white background.
- Times showed as "09:00" instead of "9:00".
- The permission note had Android's dialogs in the wrong order.

## Added after review: SMS

Requested by the owner: "if the health office sends me a reminder about a
doctor appointment, I want a notification created".
- **Services:** appointments and deadlines in SMS from services (any sender
  not in the contacts) become events and reminders, with a "נוסף: …"
  notification.
- **People you follow:** their SMS join their timeline.
- **Where it shows:** People → "שירותים" lists the services, and Settings → SMS
  turns it off.
- **Copy:** the setup step and health checks now say "וואטסאפ ו-SMS".

The owner noted that a sender's name isn't always a contact. So the app
tells them apart by the contacts link the messaging app attaches, not by
the name's language.

**Not done (follow-ups):**
- Group "כדאי לזכור" by kind, and let passing worries fade.
- A yearly reminder from a date in a detail.
- Merge the preparing and working cards on Today.
- A morning digest, a widget, editing a reminder's text.
