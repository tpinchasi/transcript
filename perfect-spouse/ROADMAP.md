# Perfect Spouse — next features

Written down on 14.10.2026, before any work on them.

**Order, decided on 15.10.2026:**
1. Next version (0.4): the voice reminder (1) and Gmail (2). Built on
   15.10.2026 (README: "Voice reminders", "Gmail"). The user tries it on
   their phone first, from Play's Internal testing track (only their email
   as a tester; their data stays), then promotes it to Closed testing.
2. Then the shopping list (6) and family members (7), together; designed
   on 15.10.2026 (below). Both built on 15.10.2026 (README: "Shopping
   list", "Family members, and the groups about them"); to try on the phone.
3. Later: the home server (4), then the iPhone version (3) on top of it.
   The cloud server (5) isn't planned.

| # | Idea |
|---|---|
| 1 | A voice reminder, recorded in the app |
| 2 | Gmail |
| 3 | An iPhone version |
| 4 | A home server on your own computer (Mac, Windows or Linux) |
| 5 | Considered: a cloud server, as AI assistants do |
| 6 | A shopping list |
| 7 | Family members, and the groups that are about them |
| — | Smaller ideas, at the end |

## 1. A voice reminder, recorded in the app

**What:** a microphone button: "תזכיר לי מחר בשמונה להתקשר לאמא" becomes a
reminder for tomorrow at 8:00, with its alarm.

**How:**
- **Recording:** in the app; RECORD_AUDIO is already declared, for
  recording the user's voice ("הקול שלי" in Settings).
- **Transcribing:** with the built-in Hebrew speech model, which takes a few
  seconds for a short clip.
- **Turning it into a reminder:** what, when, and whom it's about, with the
  same dating as messages ("מחר", "ביום שלישי", `Chats.annotateDates`). It's
  saved as the user's own, like a reminder added by hand
  (`Chats.addTask`), with its alarm.
- **Speed:** the summary model takes about a minute on the S25. Simple
  sentences ("מחר ב-8: …") could be read without it, by rules, and the model
  used only for the rest.

**Open questions:**
- Where's the button: on Today and Reminders? A home-screen widget, or a
  quick settings tile, to record without opening the app?
- If a person is named ("לאמא"), does it go on their page?
- Show the reminder to confirm or fix before saving, or save it right away
  with an undo?

## 2. Gmail

**What:** emails summarized like messages: from the people followed, and
appointments, bills and deadlines from services, as SMS from services are now.

**Two ways:**
- **From Gmail's notifications**, like WhatsApp and SMS now:
  - Nothing new to ask for, since notification access is already there.
  - Only new mail, and only what the notification shows: the sender, the
    subject and the start of the text.
  - Attachments aren't there, so PDF invitations wouldn't be read.
- **The Gmail API** (sign in with Google, read-only):
  - Whole emails, earlier ones too, and attachments (the picture reader
    handles PDFs).
  - But reading mail is a restricted scope: to publish, Google requires
    verification and a yearly security assessment by an outside auditor,
    which costs money and takes weeks.

**Suggestion:** start with the notifications, and see if the API is worth it.

**Open questions:**
- Which emails: from contacts followed only? And services, by sender like
  SMS?
- Gmail only, or any mail app's notifications?

## 3. An iPhone version

**Base:** `ios/` is the iPhone version of Call Transcripts. It already runs
whisper.cpp and llama.cpp on the phone, and takes call recordings shared
from the Notes app. Perfect Spouse's logic (prompts, reading the model's
replies, reminders, dates, merging) is in Kotlin, and would be:
- ported to Swift; or
- moved to Kotlin Multiplatform, so both apps share it.

**What iOS doesn't let apps do,** and what that leaves:

| Android version | iPhone |
|---|---|
| Calls picked up automatically, transcribed during the call | Recorded with the iPhone's recorder, shared from Notes, as in Call Transcripts |
| WhatsApp and SMS from notifications | Not possible: no app may read other apps' notifications or SMS |
| WhatsApp as a linked device | Possible to build (whatsmeow builds for iOS), but it can't stay connected in the background; it would catch up when the app opens |
| WhatsApp chat exports | Shared into the app from WhatsApp |
| Summaries in the background | When the app is open, or as a background task iOS runs while the phone charges |
| Reminders with alarms | Local notifications: no problem |
| Voice reminders (1), Gmail (2) | Possible, as on Android |

**The App Store:**
- **WhatsApp link:** the App Store requires permission under a service's
  terms to access it (guideline 5.2.2), so the unofficial link is riskier
  there than on Play.
- **Models:** they'd be downloaded after install, as on Android.

**Open questions:**
- Swift port or shared Kotlin?
- Which iPhones can run the summary model? Gemma E4B is a 5 GB file;
  Call Transcripts for iPhone has an answer to start from.
- Without WhatsApp and SMS from notifications, is the iPhone version mainly
  calls, voice reminders and Gmail, with WhatsApp by the link or by export?

## 4. A home server on your own computer (Mac, Windows or Linux)

**What:** the user's own computer does what iOS doesn't let an app do, and
what's heavy for a phone, so nothing goes to anyone else's servers.

**How:**
- **A small app on the computer** (a tray app with a settings window) runs:
  - the WhatsApp link (whatsmeow is Go, built for each system);
  - Gmail by IMAP, with a Google app password: no API, so no Google
    security audit;
  - the speech and summary models (llama.cpp and whisper.cpp, with the
    GPU where there is one: Apple chips, NVIDIA or Vulkan);
  - the chats, summaries and reminders.
- **The phone app shows and rings:** summaries and reminders come from the
  computer; reminders are local notifications. Call recordings and voice
  reminders go to the computer to be transcribed (on Android it can keep
  doing everything itself, as now).
- **Pairing:** a QR code once. Then the phone and the computer talk
  encrypted, on the home Wi-Fi, or from anywhere through a private network
  such as Tailscale.
- **Shared logic:** the app's logic (prompts, reading replies, reminders,
  dates) moves into a Kotlin module shared by Android, the computer and,
  later, iPhone.

**Gains:**
- **iPhone gets WhatsApp and Gmail**, without the phone touching them. The
  unofficial WhatsApp link lives in the computer app, which you'd distribute
  yourself, outside the App Store and Play.
- **Better and faster summaries.** A larger model, where the computer has
  the memory or GPU for one; seconds instead of a minute; no phone battery.
  The app picks the model by the computer's memory and GPU.

**Costs:**
- **The computer has to be on.** Asleep, nothing new is summarized until it
  wakes, and then it catches up. A desktop, mini PC or home server suits it
  better than a laptop. WhatsApp drops a linked device that's offline for
  about two weeks.
- **Instant alerts on iPhone** need Apple's push service, which normally
  goes through a server of yours. Without it, the iPhone updates when the app
  opens, or when iOS lets it check in the background.
- **It's for technical users**: installing, pairing, keeping the computer on.
- **More to build and keep:** the computer app, pairing, syncing and
  encryption between phone and computer.

**Open questions:**
- Start with just the computer and the Android phone (better summaries,
  less battery), then use it as the iPhone version's base?
- Does the phone still work alone when the computer is off, as now on
  Android, or only show what the computer made?

## 5. Considered: a cloud server, as AI assistants do

**What:** what Instinct and similar assistants do: their own servers read
email (Google's API) and talk to you over iMessage, SMS or WhatsApp, around
the clock, so iOS's limits don't matter.

**Why not, for now:** the messages, calls and email would be on servers,
which breaks the app's promise that nothing leaves the phone. It also costs
money to run, and needs Google's security audit for the API. The home server
(4) does the same on the user's own computer instead. A cloud option could
come back as an opt-in, for WhatsApp alone, if the home server proves too
hard for most users.

## 6. A shopping list

Written down on 15.10.2026; decided on the same day (**Decided**, below).

**What:** one list of what to buy, filled from calls and messages ("תקנה
חלב ולחם בדרך", "נגמרו הביצים") and by hand, and ticked off in the store.
Today each of these becomes a reminder of its own ("לקנות חלב ולחם בדרך"),
so five requests in a day are five reminders.

**How:**
- **From the summaries:** the model already lists the requests. Things to
  buy would go on the list instead of becoming reminders: by a section of
  their own in the prompt ("**לקנות:**"), or by reading the reminders that
  start with "לקנות".
- **One item per thing:** "חלב ולחם" is two items, and "חלב" asked for twice
  is one.
- **Bought:** ticked off in the app, or by a message ("קניתי כבר", "אל תקנה
  לחם") that crosses it off, like a cancelled event now.
- **By voice:** with the voice reminder (1): "תוסיף לרשימה חלב".

**Open questions:**
- When to remind of it: one notification with the whole list (on the way
  home, at an hour the user picks), or none, only a list to open?
- Sharing with the spouse: there's no server, so by sending the list as a
  WhatsApp message? Or importing hers?
- One list, or one per store (סופר, בית מרקחת)?
- Does it replace "לקנות…" reminders that have a time ("לקנות מתנה עד
  שישי")? Probably not: those stay reminders.

**Decided (15.10.2026):**
- **From whom:** only the people the user marks, by a switch on their page
  (a spouse, say); and by voice. Groups and services don't add to it.
- **No notification of its own:** a checklist, ticked off in the store. New
  items show in that conversation's summary as now.
- **Proposed, not asked:**
  - Items come from a "לקנות:" section of the summary, one per line, or
    "0". What has a deadline ("לקנות מתנה עד שישי") stays a reminder.
  - "קניתי כבר", "אל תקנה לחם" in a message cross an item off.
  - The list is a tab of its own, "קניות".
  - A "לשלוח" button shares it as text, to WhatsApp for example.
- **A long list in one message** (asked on 15.10.2026), as a spouse sends
  them, sometimes with headlines, must become one item per thing:
  ```
  תקנה בבקשה:
  *סופר*
  - חלב 3% x2
  - לחם
  ירקות:
  עגבניות, מלפפונים, בצל
  פארם
  1. משחת שיניים
  2. שמפו לנועה
  תודה ❤️
  ```
  - **Read by rules, not by the model:** the summary's input joins a
    message's lines into one (`Chats.summaryInput`), so the model would have
    to guess where "גבינה צהובה" ends, and a 40-item list could lose items.
    A message from a marked person is a list when it has several short
    lines (bulleted, numbered or not), or a line like "תקנה:" followed by
    them.
  - **Each line is an item;** a line with commas is several ("עגבניות,
    מלפפונים, בצל"). Bullets, numbers, checkboxes (☐ from Keep) and emoji
    are dropped; quantities and notes stay ("חלב 3% x2", "לחם, אם יש מקמח
    מלא").
  - **Headlines become sections of the checklist,** in her order: a line
    ending with ":", a bold line (*סופר*), a line that isn't bulleted
    among ones that are, or a known one (סופר, ירקות, פירות, פארם, בית
    מרקחת, ניקיון…).
  - **The rest stays a message:** "תקנה בבקשה:", "תודה ❤️", or "ותאסוף את
    נועה ב-4" go to the summary as now, with the list replaced by "[רשימת
    קניות: 9 פריטים]", so it doesn't also become reminders.
  - **Sent again, corrected:** items already on the list aren't added
    twice; a new quantity replaces the old one.
  - **Tests:** real lists she has sent, as test cases, in
    `app/src/test/resources/shopping/`.
  - **The first real list** (`list-1.txt`, 15.10.2026) adds these rules:
    - **A line of underscores** ("_______") under a line makes it a
      headline, and is dropped. Her headlines have no ":" and blank lines
      come and go, so this is what marks them: "פירות וירקות", "מוצרי חלב",
      "שונות".
    - **No opening line:** the whole message is the list, so it must be
      recognised by its shape alone (many short lines, under headlines).
    - **The amount is a number at the end** ("תפוא 8", "ביצים 2"), kept with
      the item; a new amount replaces an old one. A line with numbers inside
      ("חלב 1 נטול ו 2 רגיל") stays one item: never split on "ו".
    - **Bold inside a line is emphasis,** not a headline: "יוגורט *עשיר*
      חלבון 8" is shown with "עשיר" bold, so the right one is bought.
    - **Her spelling stays** ("תפוא", "קוטג", "מלפפון חמוצ"), and so do
      notes ("חסה לאליק", "תפוזים למיץ").
    - **The same word isn't the same item:** "מלפפון 5" and "מלפפון חמוצ"
      are two.
    - Expected: 3 sections, 29 items (11 + 9 + 9), in her order.
  - **To check on the phone:** that a list this long arrives whole through
    WhatsApp's notification.

## 7. Family members, and the groups that are about them

Written down on 15.10.2026; decided on the same day (**Decided**, below).

**What:** besides the people followed, the user says who's in the family,
kids too (who may have no phone), and which groups are about whom: "הורי
כיתה ג׳2" is נועה's class, the swimming group is איתי's. What a group says
about that child comes to the user, even in a busy group set to "רק מה
שנוגע אליי": "נועה צריכה להביא חולצה לבנה מחר", "ההסעה של כיתה ג׳ יוצאת
ב-8", a birthday party she's invited to.

**How:**
- **Family members:** a name, who they are ("הבת שלי, כיתה ג׳"), and the
  groups about them; picked on a group's page ("הקבוצה הזו קשורה ל…"), or
  from the family member's own page.
- **In the summary:** the group's prompt says who the child is ("נועה היא
  הבת שלי, בכיתה ג׳2"), and that what's for her, or for the whole class, is
  for me: a reminder, as "אני", or an event.
- **What counts as mine** (`Reminders.isMine`, "רק מה שנוגע אליי"): a
  reminder or event that names the child, or is for everyone in her class,
  counts as the user's.
- **Their page:** what concerns them, from all their groups (and calls and
  messages that mention them), in one place.

**Open questions:**
- Kids only, or also a spouse's or parents' groups ("the building's
  group" about the home)?
- A group about two kids (a sports club): both names?
- Does a family member's page replace the groups' own pages, or sit beside
  them?

**Decided (15.10.2026):**
- **Who:** anyone in the family, built for kids first: a spouse or a parent
  works the same way.
- **What counts as mine in a linked group:** only what names the family
  member, or the user. A request to the whole class ("כולם להביא חולצה
  לבנה") stays everyone's, as now.
- **Proposed, not asked:**
  - A family member is a name, who they are and nicknames ("נועה, הבת
    שלי, כיתה ג׳2, נועל׳ה"); no phone or contact needed.
  - A group links to one family member or more, from the group's page.
  - Their page sits beside the groups' pages and doesn't replace them.

## Smaller ideas

- **A smaller Play download:** the Hebrew speech model (810 MB) is now in an
  asset pack installed with the app. Either host it, for example on Hugging
  Face (ivrit.ai's model is Apache 2.0), and download it on first start like
  the other models; or deliver it right after install (a fast-follow pack).
- **Native debug symbols in the Play bundle**, so a crash in the engine
  (llama.cpp, whisper) shows where.
- **A separate package name for the full version**, so it can sit next to
  the Play one on the same phone (for testing the Play version on yours).
- **Play's SMS exception** (Permissions Declaration Form), to read earlier SMS
  in the Play version: unlikely to be granted; not worth the review delay.
- **Calls: "תגידי להם…"** (what I asked someone to do) still sometimes comes
  out as mine (BUGS.md, bug 2).
- **Not tried yet in the Play version:** reading WhatsApp's files through the
  picked folder; live transcription during a call.
