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

**Built:** the notifications in 0.4. The Gmail API is an opt-in from 0.9.37
(4.11.2026): a tester found notification-only email "did nothing", and the
user chose the API with Google's review over staying without it (README,
"Gmail"; PLAY.md, "Gmail: Google's review"). Whether Google requires the yearly
security assessment from an app with no server is unclear in its own
pages; if it does, it's about $675–1,800 a year now, not the old $15k+.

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

## 8. Phones with 8GB

A summary holds about 2.9GB: llama.cpp copies Gemma's 42 layers (about
53MB each) into memory of its own, which Android can't drop, only swap.
On an 8GB phone that leaves too little for the rest: a tester's S24 lost
its wallpaper and home screen (BUGS.md, bug 24).

**Decided (17.10.2026), from the S24 over USB:**

| Layers copied | Reading / writing, tok/s | Can't be freed | Lowest available | Killed |
|---|---|---|---|---|
| All 42 (0.8) | 10.6 / 2.5 | 2.5GB | 1.0GB | 731 processes: the live wallpaper (it didn't come back), the home screen 8 times, the keyboard 18 times |
| None | 11.5 / 3.5 | 0.2GB | 3.1GB | none |
| 14 | 15.6 / 3.4 | 0.86GB | 3.0GB | 29 background apps, in the first second of loading |
| **28** | **21.5 / 3.2** | 1.56GB | 2.2GB | 25 background apps, 24 of them while loading |
| **28, 5 threads** | **27.2 / 6.7** | 1.62GB | 2.5GB | 17 background apps |

Measured with `llama-bench`, the 4.2GB model and 7 threads, as the app does
on 10 cores. The S24 is an SM-S921B (Exynos 2400), which reports about
7.5GB of memory, about 2.4GB of it available at idle.
- **Copying all 42 is the slowest:** with no room for the copy, Android
  keeps swapping it out and killing apps to make some.
- **What's not copied stays in the file:** Android keeps as much of it in
  memory as there's room for, and drops it rather than kill apps.
- **Background apps killed while loading:** the file is read in (2.5GB in
  3 seconds) while the copy is made, and free memory falls to about 50MB
  before Android can drop file pages. These are apps Android keeps in the
  background in case they're opened again; nothing on screen.
- **Copying cuts reading time, not writing:** writing a summary is bound
  by reading memory, copied or not.
- **5 threads (half the cores) beat 7:** reading 27% faster, writing twice
  as fast; both runs started at 36.6°C. The Exynos 2400 has 6 fast cores
  and 4 slow ones (1.96GHz). llama.cpp splits each step evenly and waits
  for the slowest thread, so with 7 threads at least one of them is on a
  slow core. The S25 Ultra has no slow cores: on it (all 42 copied), 4
  threads read 62.9 and wrote 14.1 tok/s, against 69.3 and 14.8 with 6.
  The 4-thread run started 2.6°C warmer (36.4°C); about 6 seconds more per
  summary.
- **Copying only 28 on the S25 Ultra halves reading:** 36.7 / 11.9 tok/s
  with 6 threads, 31.7 / 11.3 with 4. These runs started at 37.4–37.8°C,
  3.6°C warmer than the 42-layer runs, which accounts for part of the drop.
  It has room for all 42, with nothing on screen killed.
- **A whole summary's net time, on the S25 Ultra** (4 threads, batches of
  512 as the app; a 3,000-token prompt, then 400 tokens written after it;
  load not included): all 42 copied, 79s reading + 46s writing = 2m05s;
  28 copied, 131s + 40s = 2m50s. The 28-layer run started 1.3°C warmer
  (39.3°C). Writing is the whole job's time less the prompt's, measured
  apart, so it's approximate. In a real context both are slower than
  `llama-bench`'s defaults measure (pp512, tg128 from empty).
- **Loading, on the S25 Ultra** (to the first token, 4 threads), read from
  storage, and again with the file still cached: all 42 copied 11.9s /
  7.4s; 28 copied 4.8s / 3.0s; none copied 3.5s / 2.0s. Whisper loads in
  1.0–1.8s. Not measured on the S24.
- **Background apps killed while loading on the S25 Ultra too:** with
  about 3.3GB available at idle, copying all 42 killed 116 of them in 3
  seconds, all in the background.

**Decided and built (17.10.2026). Unit-tested; not yet tried in the app on a phone:**
- **The summary model's threads: half the cores, on every phone** (from
  three quarters): 5 on the S24 (from 7), 4 on the S25 Ultra (from 6).
- **Whisper's stay at three quarters** (`Device.threads`; the summary
  model's are `Device.summaryThreads`):
  on the S25 Ultra, with whisper.cpp's own benchmark, the app's Hebrew
  model and libraries (CPU only), 4 threads took 9.2s to encode 30 seconds
  of audio against 6.5s with 6, and 9.4ms per decoded token against 4.75.
  Both runs started at 39.3°C, and a second 6-thread run gave 6.1s and
  5.0ms. A 10-minute call would take about a minute longer to transcribe.
  Not measured on the S24.
- **Layers, by total memory:**
  - **Under 9GB as Android reports it** (8GB phones such as the S24; the
    same line as `Device.memoryTight`): as many layers as free memory
    allows when the model loads, up to 28. The rest stays in the file
    (`Device.layersToCopy`). 28 from 2.7GB free, none at 1.8GB, in
    proportion between: the 28-layer run started with 2.7GB free and never
    fell below 2.15GB. The S24 at idle (2.3GB) gets 15.
  - **Above that** (the S25 Ultra reports 11.4GB): all 42, as now.
  - In the engine: `LlamaLib.nativeLoadCopying`, using llama.cpp's
    per-tensor placement (`tensor_buft_overrides`, into the CPU's first
    extra buffer type, `CPU_KLEIDIAI` here, with `use_extra_bufts` off).
    `nativeLoad`, which Call Transcripts uses too, is unchanged.
    `llama-bench` can't name that memory type without a patch.
- **Kept loaded until memory is needed, on every phone** (in place of
  `Settings.keepModelMs`'s 30 seconds):
  - After a job, the summary model stays loaded with no time limit.
  - While it's loaded and idle, the app checks available memory every few
    seconds (`ActivityManager.getMemoryInfo`) and frees it below 1.5GB, the
    line `Device.memoryTight` already uses.
  - In the runs above, available memory didn't fall below 2.5GB on the S25
    Ultra, or 2.2GB on the S24 with 28 layers copied. So it would stay
    loaded on both until another app needs the room.
  - Why: loading takes 12s on the S25 Ultra with all 42 copied, and 5s
    with 28.
  - Why the app has to check itself: since Android 14 (API 34), apps
    aren't told that memory is running low ("Apps are not notified of this
    level since API level 34"). So `TranscribeService.onTrimMemory`'s
    `TRIM_MEMORY_RUNNING_LOW` never comes on these phones (both on Android
    16), and until now only the 30 seconds freed it.
  - What it can't prevent: a check every few seconds is slower than
    Android's killer, so opening a heavy app (the camera) can still close a
    few background apps before the model is freed.
  - **Whisper is freed right after each use,** since it loads in 1.0–1.8s.
    The code already does this wherever whisper is loaded: calls, live
    calls, voice messages and voice reminders (`Pipeline.closeWhisper`).
    Keep it that way. The S25 Ultra's app once held about 760MB while idle;
    when looked at again it held 110MB (6MB native heap), so what that was
    is unknown.
- **On phones under 9GB, also: never next to the speech model.** That's in
  the code (bug 24), not tried on the S24.
- Then set the Play device rules (RAM) to match.

## 9. Phones other than Samsung

Done (17.10.2026; README "Other phones"): recordings from any maker's
folder, who and when from many name shapes, a nameless recording matched
to its call, and recordings shared by hand from Google's Phone app. Setup
asks and explains per Phone app. Tried on the emulator only: no one had a
phone of another maker, and Android's emulator runs only Google's software.

What's known (research, 17.10.2026):
- **Google's Phone app** (Pixels, and many Xiaomi, OnePlus, Motorola and
  Nothing phones outside China): recordings stay inside it; no other app
  can read them. It announces the recording to both sides; "Always record"
  works for chosen numbers. Each recording has a Share button: that's the
  way in.
- **Makers' own dialers**, where they're on (mostly Chinese and Indian
  models): shared folders other apps can read with the audio permission.
  - OPPO/OnePlus/Realme: `Music/Recordings/Call Recordings/` (older:
    `Recordings/Call Recordings/`), "name or number-yyMMddHHmm" (seen in
    bcr-gui's issue 100), MP3.
  - Huawei/Honor: `Sounds/CallRecord/`, "name@number_yyyyMMddHHmmss", AMR.
  - Xiaomi: `MIUI/sound_recorder/call_rec/`, MP3; vivo: `Record/Call/`
    ("number-date-time"); Asus: `Recordings/callrecordings/` ("Call
    recording N" since Android 13). Their exact names: not confirmed.
  - Whether any of them record on Israeli phones: unknown.

Left:
- One real recording from each maker's phone, to confirm the names (the
  parser takes any time at the end; a nameless file falls back to the call).
- An AMR recording (Huawei's) decoded on a phone: Android has the decoder,
  but the Mac had no AMR encoder to make a test file.
- Each maker's auto-record steps (`Recorders.howTo`) checked on its phone:
  they're from web guides, in English; the Hebrew menu names are guessed.
- Transcribing during the call on other recorders, if any writes AAC as
  it goes.

## 10. The look, and first start

Done (17.10.2026), from the designer's screens (the "EasyLife UX and
onboarding" canvas; README "First start" and "Screens"): the calmer look,
three tabs (בקרוב, אנשים, משימות), fixed lists, the mic's new flows, a
person's page with its settings in one sheet, first start in 4 screens with
"לא עכשיו" sheets, בקרוב's first-time state, and the tour. Tried on the
emulator, screen by screen.

Left, or done differently:
- **"לערוך" on a reminder saved by voice:** the message has only "לבטל"
  (Android's message bar has one action); it's edited from בקרוב.
- **A task said by voice** is confirmed in the sheet, not in a dark toast.
- **The font:** Rubik, bundled (the canvas has Noto Sans Hebrew); the
  name in the welcome text: EasyLife (the canvas says "focus").
- **"כתובות מייל" as something to follow:** not possible; email comes from
  the people followed.
- **The rest of the screens** (all reminders, a call, a WhatsApp summary,
  Settings) only took the new colours and section titles.
- **Not tried on the emulator:** the mic's flows past listening (the
  emulator has no microphone).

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
