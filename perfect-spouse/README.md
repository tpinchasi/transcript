# IFocus — Perfect Spouse (Android)

The app is called IFocus (since 18.10.2026; before that EasyLife, and until
15.10.2026 "שמתי לב"); Perfect Spouse is
the project's name here.

A Hebrew app that keeps track of what the people who matter to you say and
ask for, in calls and on WhatsApp. It sums up each conversation and reminds
you of what was asked of you, on time ("buy milk on the way", "Dana's
birthday on Thursday"). It also keeps the personal details worth
remembering: what they liked, what's on their mind, gift ideas.

It is built on the [Call Transcripts](../android/README.md) engine and has
the same requirements:
- Everything runs on the phone.
- Speech to text uses whisper.cpp with ivrit.ai's Hebrew model.
- Speaker labels use sherpa-onnx.
- Summaries, reminders and reading pictures use Gemma 4 E4B through llama.cpp.
- Calls come from the phone's own call recorder: Samsung's, another maker's
  (Xiaomi, OPPO, Huawei…), or shared by hand from Google's Phone app (see
  "Other phones").
- WhatsApp messages come from WhatsApp's notifications, or, if the user
  links it, from WhatsApp itself as a linked device
  ([whatsmeow](https://github.com/tulir/whatsmeow), see below).

How it's put together, flow by flow, with the component and the model at
each step: [ARCHITECTURE.md](ARCHITECTURE.md).

Nothing is uploaded anywhere. What's different is that this app is for
everyone, not for its developer:

- **No technical settings.** The user never sees model choice, CPU threads,
  decoding, language, speaker count, timings or "model loaded" notices. These
  are fixed at what Call Transcripts found works best (`Settings.kt`).
- **First start does the setup.** It downloads the models by itself and asks
  for every permission, each one explained in plain Hebrew first.
- **Built around people, not recordings.** You pick the people to follow.
  Each person gets one page with their calls and WhatsApp together, and there
  is one list of reminders across everyone.
- **Hebrew, right to left,** whatever the phone's language, with gender-neutral
  wording throughout.

The UX was designed and then reviewed by a UX architect (an AI agent): first
a review of Call Transcripts' UI and a spec for this app, then a review of
the implementation against that spec. The fixes from that second review are
in, and every screen was run on an Android 15 emulator with sample data
(onboarding with the network off, and Today, Reminders, People, a person,
a call, a WhatsApp summary and Settings with data loaded).

## Install

Set up the Mac the way Call Transcripts needs it (see
[../android/README.md](../android/README.md#install)), plus Go for the
WhatsApp link (`brew install go`). Connect the phone by USB, then:

```bash
./deploy.sh
```

This does four things:
1. Makes the Hebrew speech model once, if Call Transcripts hasn't already.
2. Builds the app with that model inside (about 850MB). The build also
   compiles the WhatsApp link (`whatsapp/`, Go) with gomobile.
3. Installs the app.
4. Copies Gemma over USB if it's on the Mac (`~/.cache/slm-models/`). This
   is much faster than downloading it on the phone.

Then the app opens on the phone and walks you through the rest. Without USB,
send `app/build/outputs/apk/release/app-release.apk` to the phone and open it.

**Shared engine.** The engine isn't copied:
- The llama.cpp module is `../android/llama`, used as is (`settings.gradle.kts`).
- The native code is built from `../android/app/src/main/cpp`.
- The sherpa-onnx `.aar` is shared in `../android/app/libs/`.

A fix to the engine there is a fix here too. The Kotlin classes that hold
the native functions keep their original package
(`io.github.tpinchasi.calltranscripts`, `NativeBindings.kt`), because the
native symbols are named after it. Everything else is in
`io.github.tpinchasi.perfectspouse`.

## First start

The designer's screens (the "EasyLife UX and onboarding" canvas, 17.10.2026):
four screens, then בקרוב (`OnboardingScreen.kt`). It resumes where it was
left off, and every step can be skipped.

1. **Welcome:** what you get, on an example (a WhatsApp message becoming a
   task and an event), three lines (no effort, no forgetting, only who you
   chose and only on the phone), and the one-time download, over Wi-Fi.
   "בואו נתחיל" starts the download: Gemma 4 E4B, 4.2GB, plus its pictures
   part, 0.56GB (see "The summary model and its pictures part"), through
   Android's DownloadManager, which carries on with the app closed. Calls and
   voice messages are transcribed meanwhile (the speech model is in the APK);
   what waited for the summary model is summarized when it's done
   (`Backlog.kt`). Summaries asked for meanwhile, such as "להביא מה שכבר
   היה" right after adding someone, are kept as asked, with their days, and
   done first when it is; until then they're under "מחכים להורדה" in "מה
   קורה עכשיו", with the calls waiting, and בקרוב says how many. They used to
   be dropped unseen, and history brought in before the first summary was
   never summarized (17.10.2026).
2. **Three permissions, by what they're worth.** Each page: "שלב N מתוך 3",
   what it's for, an example of what it brings, what Android is going to say
   (its exact words, before it says them), what the app won't do, and
   "לאפשר" / "לא עכשיו". The download's progress is at the top.
   - **Messages:** notification access (WhatsApp, SMS, Gmail). If it comes
     back still off, the app explains Android 13's "restricted setting" for
     apps installed from a file.
   - **Calls:** call recordings and phone state; then, if it isn't on, the
     Phone app's auto-record, with that maker's steps (`Recorders.howTo`).
     With Google's Phone app, only phone state, and how to share a recording
     (see "Other phones").
   - **Reminders:** notifications. Exact alarms come with `USE_EXACT_ALARM`,
     which is granted at install.
   - **"לא עכשיו"** opens a sheet: what's lost without it, and that Settings ›
     הרשאות turns it on any time; "לאפשר גישה" or "להמשיך בלי".
3. **בקרוב, the first time** (no one followed yet): "הי, טוב שבאת!", one next
   step ("להגדיר אנשי קשר רלוונטיים" › "מי חשוב לך?": people and WhatsApp
   groups, each with what they are to the user (below); the user's name for
   the summaries, kept as it's typed, and right under it 30 seconds of their
   voice, so calls say their name rather than "דובר 1"), the download, which
   of the three is on ("דילגת על זה · להפעיל"), and where tasks and events
   will appear. "מי ומה" starts the tour.

The rest is asked when it's needed, or found in Settings › הרשאות: background
work, the folder for voice messages and pictures, linking WhatsApp, earlier
SMS. Before, first start was 13 screens with 6 trips into Android's settings.

## Screens

The designer's screens (17.10.2026), in their look (`Theme.kt`, `Look.kt`):
an off-white ground, one colour (terracotta) only for what can be pressed,
section titles small and grey, one line per item with its time on the side,
where it came from as a small icon, an event's date as a block, and anything
missing as one quiet line instead of a red banner. With the phone dark
(Samsung's power saving turns it dark) the same look in dark colours: text
and icons without a colour of their own take the theme's (they were black,
unseen, on first start's pages), and Android doesn't darken it again
(`Theme.IFocus`, `forceDarkAllowed` off; 17.10.2026).

**Tabs.** In RTL order, from the right: **אירועים · אנשי קשר · משימות** (were
בקרוב · אנשים · משימות until the UX expert's review, 21.10.2026). The round
mic button is on אירועים and משימות; the gear is on אירועים.

**אירועים** (was בקרוב, and היום before it; `SoonScreen.kt`):
- one quiet line for each thing missing ("שנתחיל לסכם שיחות? לאפשר"), and,
  until WhatsApp is linked or turned down, "שנקרא גם את מה שענית בוואטסאפ,
  וצ׳אטים מושתקים? לחבר" (the linking screen, below);
- the download while it's going, and what's being worked on ("מסכמים את
  השיחה עם אשתי…" › "מה קורה עכשיו");
- "N משימות פתוחות", which opens משימות;
- reminders and events with a day, by day: באיחור, היום, מחר, השבוע (a day
  with nothing is left out). Today's and tomorrow's show their time on the
  side; this week's, the day's block. What to bring for an event is its
  second line.
- "עוד N בהמשך · כל האירועים": every event (`RemindersScreen`,
  `eventsOnly`). A reminder's notification opens all of them, tasks and
  others' too ("משימות ואירועים"), at that one; swipe for done or an hour
  later.
- a tap opens the item's sheet: "סימון כבוצע", "סימון כמועדפת", "שיוך לקבוצת
  משימות", "שינוי מועד לתזכורת" (a new time, or "ביטול התזכורת"), "שיתוף",
  "שינוי מועד האירוע", "יצירת אירוע חוזר", "מה יצר את…?", "מחיקה". No icon
  of where it came from beside items: the sheet says.
- a swipe (0.9.39, `ui/Swipe.kt`): from the right, the start in Hebrew, a
  task is done; from the left, a task or an event is deleted. Each says so
  with "ביטול". The same on every list of them.

**משימות** (was קניות; `TasksScreen.kt`):
- **משימות מועדפות:** tasks the user starred (`ChatTask.favorite`), first.
- **קבוצות משימות** (were רשימות קבועות): the shopping list (`ShoppingScreen`),
  and lists of the user's own ("לפני שבת", `Lists.kt`): a checklist kept as
  it is. A task is put in one from its sheet ("שיוך לקבוצת משימות": it moves
  there, "לבטל" brings it back). "+ קבוצת משימות חדשה" asks its name and **מה ייכנס לרשימה**,
  in the user's words ("מה שצריך להכין או לקנות לשבת: פרחים, חלה, יין").
  With that, the list fills itself as the shopping list does: after a
  summary, the user's tasks without a time (with a day, it goes with them:
  "לקנות פרחים וחלה · 24.10") are put to the summary model in one short
  question, which of them goes on which list (`Lists.fromTasks`);
  those go on the list, with who asked ("מ-מיכל"), instead of into משימות,
  and the summary's notification says so ("ל״לפני שבת״: פרחים"). Recent
  ones only: going back over old messages fills no list. On the Mac
  (llama.cpp, the app's model, 17.10.2026): 7 tasks and 2 or 3 lists, all
  right in 3 of 3 runs each, the rest left as tasks.
- **משימות:** what's to do, with where it came from ("אמא · בשיחה היום"):
  with a day ("עם מועד"), by its day, and when; then without one ("בלי
  מועד"), newest first. Ticked off: "N הושלמו ›". The ones with a day since
  0.9.35: בית has only today's and late ones, so a task for tomorrow or
  later had been on no tab until its day.

**The mic** (`VoiceReminder.kt`):
- from בקרוב: "מה ליצור?" while it listens, with "משימה" and "תזכורת" to
  pick. A day and a time said: a reminder, saved at once ("נוצרה תזכורת: …"
  with "לבטל"). Otherwise "איך לשמור את זה?": a task (shown once more, to
  fix, before saving) or a reminder ("מתי להזכיר?": tonight, tomorrow
  morning or evening, next week, or a day and time).
- from משימות: no date said, a task at once ("נוספה משימה" with "לבטל"); a
  date said, "משימה או תזכורת?".
- from the shopping list, or "תוסיף לרשימה…": things to buy.

**אנשים** (`PeopleScreen.kt`): "+ להוסיף" (contacts, recent callers, a WhatsApp
group), and each one followed with who they are and what's next with them
("2 משימות · אסיפת הורים מחר"). Below: those no longer followed, the family,
services that send appointments by SMS, and "אולי גם…" (people called often).

With WhatsApp read directly, "להוסיף" also has **מוואטסאפ**:
- what it lists: the contacts saved on the phone that have WhatsApp, and
  all its groups, even muted ones, which notifications never show
  (`wa.Contacts`, `WhatsAppContactsSheet`);
- order: the most recently active first, searchable by name or number;
- a person is added by their name on the phone and their number, so their
  calls and SMS are theirs too.

**A person's page** is about them: who they are and what's read from them
(and "שיחות לא מחוברות" if calls aren't), **לעשות** (with "+ להוסיף"),
**בקרוב** (events), **מה היה** (calls and messages in one timeline), and one
row for **דברים לזכור** (personal details, below). How the app treats them is
one sheet behind the settings button, its top the same as "על X" (from
"לספר" on their page; `ProfileFields`):
- **what they are** (`Kinds.kt`): people (אשתי, בעלי, בת/בן הזוג, אמא, אבא,
  הבת/הבן שלי, אח, אחות, חבר, חברה, עמית/ה לעבודה, מנהל/ת) or groups (הורי
  הכיתה, ילדי הכיתה, חוג, עבודה, משפחה, חברים, הבניין), also asked when
  they're added. Each sets the rest by default: what to show, what the
  summaries focus on, what becomes a reminder, the shopping list (a partner:
  everything, with the shopping list; a co-worker or a class's parents: only
  what concerns the user, reminders only of their kind). Another kind
  changes only what wasn't changed by hand; "להחזיר את ההגדרות של ׳X׳"
  puts all of them back;
- who they are, in the user's words; **מה להראות לך** (`ContactProfile.show`):
  הכול, רק מה שקשור אליי (a summary only when it brought a reminder or an
  event: busy groups), רק סיכומים, רק התראה על מה שביקשתי;
- **מה יגיע אליך:** what will come of it, in three lines, worked out as the
  summaries are (`Kinds.outcome`): summaries (and what they focus on),
  reminders (all, only of a kind, or none) and notifications (only with a
  reminder or event for the user, or none). It changes
  as things are chosen and written, so each choice is seen to do what it
  does;
- what matters to you (the summaries' focus; with an alert, what to alert
  on), what to remind you of (reminders only of that kind; hidden where
  there are none), each saying what it changes; the shopping list switch
  (people), or hiding a group's notifications;
- family, earlier calls and messages, summarizing again;
- stop following, or delete everything about them. A service (a clinic, a
  bank) has keeping all its messages, and "להפסיק לקרוא ולמחוק".

**The tour** (`Tour.kt`): "מי ומה" on אירועים (always; it asks first) and
"סיור קצר" in Settings: five steps over the real screens, one area lit and
one card each (אירועים, open tasks, the mic, people, משימות), "לדלג" at any
point. The settings tour is in Settings too; the help has no tours.

**A week back.** A person's page keeps a week (`People.pruneHistory`, every
6 hours, `Chats.pruned`):
- **Deleted:** messages (with their voice messages', pictures' and videos'
  files), summaries, call transcripts, and reminders done, from more than a
  week ago.
- **Kept until you delete them:** open reminders, events and "כדאי לזכור"
  details.
- **Waiting for their summary:** messages not summarized yet stay up to
  another week, so bringing in a month still works. Its reminders and
  details stay, its messages and summaries go once summarized. A message a
  reminder came from may then be gone.
- **Calls:** a forgotten call keeps a mark (`Store.forget`). Its recording
  is still in the Phone app, so without the mark it would be taken for a
  call not transcribed yet, and transcribed or offered again.
- **Before:** the history was never deleted; nothing pruned it.

**Call page.** The summary comes first, then the call's reminders, events
and details. The whole call (player and transcript) is folded below. Tapping
a speaker asks "מי מדבר כאן?". "זה אני" also teaches the app your voice as
it sounds in calls.

A call stays after its recording is deleted in the Phone app: calls are
listed from the saved transcripts (`Store`), and only the player needs the
recording. A summary that failed is remembered (`<name>.summary-error`), so
the call says so and offers "לנסות שוב" instead of "summarizing soon" forever.

**WhatsApp summary page.** The summary, its reminders, and the messages
themselves, folded. Voice messages can be played, with their transcript, and
pictures and documents show what was read in them.

**Settings** has:
- "הרשאות": every permission and setting the app needs, "פעיל" or "לאפשר"; "סיור קצר" under עזרה
- your name and voice
- where to read WhatsApp from: its notifications, or directly (below)
- whether to notify when a summary brings something for the user. Since
  18.10.2026 (0.9.4) a summary is notified only if it brought a reminder or
  an event, or changed one, whatever the person's settings: one with nothing
  to do was "simply annoying" (the user). It's on their page and in "מה
  חדש".
- privacy, with "delete all the data"
- storage
- help

## Two versions: full, and Google Play

`deploy.sh` installs the **full** version (the `full` flavor, signed with the
debug key). The **Google Play** version (`play`, `./gradlew
bundlePlayRelease`) is the same code without what Play's policies don't allow
this app: reading the SMS inbox, "All files access" (WhatsApp's media folder
is picked instead: `WhatsAppFolder`), exact alarms without asking; and the
speech model isn't built in: it's downloaded on first start with the
summary models, from the app's own Hugging Face repo (until 22.10.2026, an
install-time asset pack, 810 MB in every download from Play). Both target
Android 16 (API 36), and their native libraries are aligned for 16 KB pages.
What's left to do to publish it: `PLAY.md`.

## SMS: appointments and deadlines

New SMS are read from the messaging app's notifications (`MessageListener`,
`Sms.kt`), with the notification access the app already has for WhatsApp.
That works with Samsung Messages and Google Messages. Reading the phone's
SMS (`READ_SMS`) is only for bringing in earlier ones when someone is added
(see below).

Each SMS goes one of two ways:

- **From someone you follow:** it goes into their timeline with their
  WhatsApp messages, and is summarized the same way.
- **From a service** (a clinic, a bank, the city, a courier): only an
  appointment, a payment, a deadline or a delivery that says when is read,
  or a parcel waiting to be picked up. One-time codes and ads are
  not. An ad is one marked "פרסומת", or with a way to unsubscribe and a
  sales pitch ("הנחה", "10%", "מבצע"): `Sms.isAd`. A way to unsubscribe
  alone isn't enough, since a clinic's appointments come with "להסרה" too.
  A followed service's ads aren't read either. The app summarizes it a
  minute after it arrives:
  - The appointment becomes an event, reminded of that morning, or the
    evening before if it starts before 11:00.
  - A deadline becomes a reminder ("לשלם ארנונה" by 31.10).
  - A delivery coming on a given day becomes an event ("משלוח מ-KSP מגיע",
    today at 14:00), and a parcel at a pickup point a reminder to pick it up
    by its last day. A delivery due that day had been dropped as not worth
    reading (BUGS.md, bug 23). Tried on made-up SMS, 3 runs each: the
    delivery with its hours and the locker came out right every time; a post
    office's letter got no reminder, though it's kept and summarized.
  - A notification says what was added: "נוסף: תור לד״ר אורית כהן · 20.10
    ב-10:30".
  - Services are listed under **שירותים** on the People tab. A service's page
    can stop its messages from being read.

You don't follow services. Settings → SMS turns the whole feature off.

**What counts as a service.** A sender that isn't in the phone's contacts:
a sender name ("Maccabi", "מכבי"), a short code, or a stranger's number. The
messaging app says which: a saved contact's message carries a link to the
contact, and a sender name or a stranger's number has none (checked on
Google Messages). Without that link, the app guesses from the name. A
contact you don't follow is never read.

**Tested** on an Android 15 emulator, with real SMS sent to it and Gemma
running on it. Results:
- A clinic's appointment SMS from "Maccabi" became an event with the right
  date and time, plus the "נוסף" notification.
- A saved contact's SMS was not read.
- A one-time code was skipped.

The prompts were also tried with llama.cpp on the Mac. They gave:
- the clinic's appointment, and "לאשר הגעה" as a task
- a fasting blood test "מחר בשעה 08:15", reminded the evening before
- a city tax bill, due 31.10

Dates written in numbers ("20/10", "31.10", "20.10.26") now get their full
date next to them, as "מחר" already did (`Chats.annotateDates`). Day comes
first, and a year-less date that's months past is next year's.

For a service, the model gives requests like "לאשר הגעה" the appointment's
time, which is too late to be useful, so they get no time of their own. Tasks
that just restate the appointment ("להגיע לתור") are dropped
(`Chats.forService`).

**Limits:**
- New SMS are read only if they show a notification. Earlier ones come in
  only when the user brings them in (below).
- **Android 15 hides "sensitive" notifications from apps like this one, to
  protect one-time codes.** The text arrives as "Sensitive notification
  content hidden", so those are skipped. On the emulator this happened to
  every SMS from a 4-digit short code, and never to a sender name or a
  regular number. If a clinic's reminders come from a short code, check on
  the phone that they're read.
- On the 6GB emulator, Android sometimes killed the app while it loaded the
  5GB model. The message wasn't lost: waiting messages are summarized the
  next time the app opens (`Backlog`). Phones the app is meant for have more
  memory.

## Gmail: emails from people, appointments and bills

Emails are read from Gmail's notifications (`Mail.kt`, `MessageListener`),
with the notification access the app already has: no Google sign-in, so
none of the restricted Gmail access that would need Google's security
review (ROADMAP.md). A new email's notification has the sender's name (as
Gmail shows it, not the address), the subject and the first lines; not
the attachments.

- **From the people followed** (by that name): every email, into their
  timeline, summarized with their messages ("סיכום מייל · …", "במייל").
- **From anyone else:** as a service's SMS (above): only an appointment, a
  payment or a deadline, never an ad, into the sender's own list.
- **Blocking:** "להפסיק לקרוא ולמחוק", one button on a sender's
  notification (`BlockSender`) or their page (`People.stopReading`), by
  the name shown: a store that writes from a new address each time
  ("AliExpress") stays blocked. Its SMS and emails aren't read any more,
  and what was kept from it (messages, summaries, reminders) is deleted;
  the page asks once first. Blocked senders are listed in Settings, with
  "להחזיר"; the list is shared with SMS.
- **Said where people look** (asked for, 19.10.2026): senders are read until
  blocked, not chosen first, and that wasn't said for SMS. Settings' "SMS
  ומיילים" opens with it (what's read from a sender nobody chose, how to
  block, contacts not chosen aren't read at all), the list is "שולחים
  חסומים", אנשים' "שירותים" says where to block, and the first service
  notification ever adds one line about it (prefs "hints").
- Settings → "SMS ומיילים" → "תזכורות ממיילים ב-Gmail" turns it off.
- **Following someone who only emails:** "להוסיף" › "ממיילים" lists who
  emailed lately (their names only, `Chats.emailSeen`), and "לפי שם השולח"
  takes the name as Gmail shows it. Their emails are then theirs, as a
  person's, from then on.
- Not yet: other mail apps (Samsung Email, Outlook).

**Whole emails, from Gmail itself (opt-in, 0.9.37; asked for 4.11.2026).**
Notifications leave a lot out: only what Gmail notifies of (by default its
"Primary" tab, not "Updates", where bills and appointments land), and only
its first lines, without attachments. A tester on 0.9.35 found emails "did
nothing". Settings → "SMS ומיילים" → "מיילים מלאים מ-Gmail" (off by
default) connects Gmail by the Gmail API (`Gmail.kt`, `ui/GmailSettings.kt`):
- **Permission:** read-only, `gmail.readonly`, on Google's own screen
  (`rememberGoogleAuth`, as for sharing), held by Play services. It's a
  restricted scope: Google's review is in PLAY.md, "Gmail: Google's review".
  Until it's approved, Google shows "Google hasn't verified this app" first,
  and at most 100 users can connect.
- **When:** a Gmail notification for the connected account (its header
  names the account, `Mail.Email.account`) makes the app read what's new in
  Gmail a few seconds later (`Gmail.soon`), instead of the notification's
  text; and `GmailJob`, every 30 minutes with a network, reads what came
  without a notification. What's new is Gmail's history since the last read,
  from the moment it was connected; nothing from before.
- **What:** new mail in the inbox, not promotions, social, spam, drafts or
  the user's own (`Gmail.wanted`). Its text is the plain part, or the HTML's
  text, with a quoted reply cut ("On … wrote:", "בתאריך … מאת …:"), at most
  4,000 characters. It has the sender's name and address. PDFs, Office files
  and pictures someone attached (not a signature's logo), up to 10 MB and five
  per email, go next to WhatsApp's files and are read the same way
  (`readMedia`), each as a message of its own ("📎 הזמנה.pdf").
- **Then** as a notification's email (`Mail.deliver`, shared by both ways):
  from someone followed, into their timeline; from anyone else, only an
  appointment, a payment or a deadline.
- **When it can't:** offline, a hiccup, or the permission to give again
  ("צריך לאשר שוב את Google", with "לאשר שוב" in Settings), the
  notification's email is delivered as before. "לנתק" takes the
  permission back from Google (`GoogleAccess.revoke`, Gmail's scope only).
- Everything stays on the phone: nothing is sent, changed or deleted in
  Gmail, and nothing goes to us (PRIVACY.md).
- **Tried end to end on the emulator** (4.11.2026, tpincha@gmail.com).
  Connected through Google's screens; two emails and a PDF were read from
  Gmail; the summary made the event and its task; then disconnected. Older
  Play services (the emulator's, 2024) can't revoke or clear a token: the
  phone's side is cleared first, and Google's calls are given up after a
  few seconds (`GoogleAccess.revoke`, `forget`). Not yet tried on a phone.

## Voice reminders

"תזכורת קולית", on Today and Reminders, and as a home-screen widget
(`VoiceReminderWidget`, which opens the app already recording):
"תזכיר לי מחר בשמונה להתקשר לאמא" becomes a reminder for tomorrow at
8:00, with its alarm (`VoiceReminder.kt`, `ui/VoiceReminder.kt`).

1. **Recorded** for up to 30 seconds (`Mic`), then written down by the
   built-in Hebrew speech model; the recording is deleted. Whisper looks
   at the recording's length plus 5 seconds (`VoiceReminder.window`,
   `nativeTranscribeWindow`), not the 30 seconds it always takes. On the
   S25 Ultra, 2–10 seconds took 2.4–4.6s instead of 6.8–10.1s, with the
   same words for 4 reminder sentences. Cut to the length alone it repeated
   itself; with twice the length, 2 seconds lost a word (17.10.2026, 15
   clips, the app's model). Calls keep the whole 30.
2. **Read** by the summary model, for three lines: what, when, and who it's
   about, of the people followed (not groups: "Noa's dentist" went on her
   class's group). Dates are written next to "מחר", "ביום שלישי", "בעוד
   שעה", "בעשרים לחודש" first, as for messages, and the model copies them.
   "היום בשמונה" said in the afternoon is 20:00.
3. **Saved:** a day and a time said, at once, with "לבטל"; otherwise as a
   task or a reminder, as the user picks (see "Screens": the mic). It goes
   on the page of whoever it's about, or the user's own list
   (`Reminders.SELF`).

Tried on the Mac with 9 typical sentences, 3 runs each: all right. On the
emulator, end to end: about 15 seconds from "סיימתי" to the sheet (5 of
them loading the model).

While it listens, music and the like pause (audio focus). In the car, or
with a Bluetooth headset, it listens through their microphone (hands-free,
`Mic.record`, Android 12 on), and says so ("מקשיבים דרך ״…״"): on
20.10.2026 in the car, with Android Auto playing Spotify and Waze, it had
listened through the phone's own, in its holder, and didn't hear the user.

While it records, writes down or shows what it understood, only its own
buttons close the sheet: a tap beside it had closed it, and what was said
was lost (BUGS.md, bug 22).

### Repeating reminders

A reminder can repeat: every day, every week (on given days, or on its
own), every month or every year (`Repeat.kt`). Ticked off, it moves on to
its next time rather than being done, as in the phone's own reminders; one
never ticked off stays where it is. "לבטל" puts it back.
- **By voice:** "כל יום ראשון ורביעי", "כל בוקר", "פעם בחודש", "כל שנה" are
  read from the words themselves (`Repeat.parse`), not by the model. Its
  first time is the model's if that's ahead and on one of its days, else
  the next one: said on a Friday, "כל יום ראשון בשמונה" is the coming
  Sunday at 8:00. The sheet has a "חוזר" choice to change it.
- **In the reminder's sheet:** "לחזור על התזכורת"; and for a repeating one,
  "לדלג על הפעם הזו" or "למחוק את כל הפעמים".
- **From messages and calls, once the user says yes:** the model adds "|
  חוזר: כל יום שלישי ב-17:00" to a reminder said to repeat. The reminder
  is saved as it is, with the suggestion (`ChatTask.repeatSuggested`); the
  row says "חוזר כל יום שלישי?", and its sheet has "להפוך לתזכורת חוזרת"
  and "לא חוזרת". Tried on 4 chats, 3 runs each (17.10.2026): a child's
  weekly pickup and a mother's nightly pill were marked every time, with
  their hour 5 times of 6; a class's weekly book 2 of 3; a chat with
  nothing repeating, never.

## Requests said aloud

Turned on in Settings (״בקשות בקול״), the phone listens at home for a
sentence that opens with the owner's name — ״היי תומר, אני צריכה שתוריד את
הזבל״ — in the voice of someone they chose, and makes it their task, on that
person's page, with a notification (״משימה חדשה: להוריד את הזבל · בקשה
בקול״). ״תומר איפה אתה״, ״בוא לאכול״ or talk that names him make nothing.

- **Listening** (`ListenService`, `Listen`): a microphone foreground service
  (Android's notice and green dot), with a sound gate: ivrit.ai's Hebrew
  streaming model (zipformer2-66m-streaming-he, 73MB, CC BY 4.0, downloaded
  when it's turned on) runs only on sound, the 2.5 s before it replayed. Its
  keyword spotter listens for a greeting and the name, its transcription for
  the name within a sentence's first words; either wakes it. Paused outside
  the hours chosen, during calls, while the app records, and with no voice
  chosen. Android lets a background app open the microphone only from a
  service started on screen: after a restart, a notification asks to open
  the app.
- **Whose voice** (`Voices`): each person chosen says ״היי <name>״ five times
  and a sentence (Settings): each try is checked as the service would hear it,
  and their voiceprint kept (the speaker model calls use). A sentence in
  another voice is dropped, its words not kept.
- **A request?** (`VoiceRequests`): Gemma, asked first only whether it's a
  request (P(״כן״)), then what and when, as a voice reminder is read; a time
  only if one was said.

Tried on the S25 Ultra (29.10.2026, a test app, the owner's voice from across
the room): English keyword models don't hear the Israeli ״היי תומר״ at all;
the Hebrew model's spotter and transcription together caught it said
naturally 7 of 10, ״שלום/אהלן תומר״ 5 of 5, with no false alarm on ״היי
עומר״, ״הייתי אומר״, ״היי לידור״ or ״תומר״ alone; 0.57–0.67% of the battery
an hour with the gate (the microphone most of it). Gemma on the Mac: 15 of
15 sentences right (`VoiceRequestsMacTest`). On the emulator, the app itself
on the same recording: the requests' voice recognized, every ״היי תומר״
alone left, ״אז תומר, אתה יכול להביא את המפתחות…״ made a task.

## Finding a task or an event

The magnifier on אירועים and משימות (`ui/SearchScreen.kt`, `Search.kt`). Typed
words find what has them at once, each in its forms ("לנועה", "השיניים",
the start of a word as it's typed), in what the item says or whose it is.
A question, typed (then the search key) or said (the field's microphone,
the app's own speech model), is read by the summary model into three
lines: words to look for, with ones that may be written instead ("רופא
שיניים": "תור"); whom, of the people and groups that have items; and the
days asked about (the week, the weekend, next week and the month are in the
prompt, and dates next to "מחר", "ביום שלישי" as for voice reminders).
Tasks or events only when the question says so ("אילו אירועים…"), from its
words: the model, asked, made "מתי החתונה של יעל" events only. With whom or
days, the words only rank what's found. Open and done ones, ahead and past.

Tried on the Mac with the same model on 16 questions, 3 runs each: words,
whom and days all right (20.10.2026); on the emulator, a question said to
results in about 10 seconds.

## Shopping list

"קניות", a tab of its own: one list of what to buy, by the headlines it
came with, ticked off in the store (`Shopping.kt`, `ui/ShoppingScreen.kt`).
What comes onto it:

- **From the people the user marks:** "רשימת קניות" on a person's page
  (`ContactProfile.shopping`; people only, not groups or services).
  - **A list in one message**, as a spouse sends them, is read by rules as
    it arrives (`Shopping.readList`), not by the model: the summary's input
    joins a message's lines into one, so the model would have to guess
    where "גבינה צהובה" ends, and a long list could lose items. Headlines
    are lines underlined ("______"), ending with ":", in bold, known ones
    ("פארם"), or unbulleted among bulleted lines; an item is a short line,
    and a line with commas is several. Amounts stay with the item ("תפוא
    8"); "*עשיר*" inside one is shown bold. The message's other lines
    ("תודה", "ותאסוף את אליק ב-6") are summarized as before, with the list
    said as "[רשימת קניות: 29 פריטים]". A real list (29 items under three
    headlines) is the test case, `app/src/test/resources/shopping/`.
  - **A request in a sentence** ("תקנה חלב ולחם בדרך הביתה") is read by the
    summary, as a reminder ("לקנות חלב ולחם בדרך הביתה"), and goes on the
    list instead, item by item (`Shopping.fromTasks`): the user's, with no
    date or that day's without a time. A later date is a deadline, and
    stays a reminder ("לקנות מתנה ליום ההולדת ביום שישי"). On the emulator
    the model once gave her request to her ("מיכל: לקנות חלב"), so if what
    she wrote says "תקנה" or "תביא" with the thing, it's the user's anyway.
    Only for recent messages and calls: what's brought in from before stays
    reminders.
  - **"קניתי כבר", "אל תקנה לחם", "בלי ביצים"** in a message, from either
    side, ticks the item off (`Shopping.crossedOff`).
  - **More after the list, one message at a time** (`Shopping.addsToOpenList`;
    30.10.2026: the morning after a list, "תפוא שק", "זיתים" and "אין לבנה"
    went nowhere). Their list stays open for 24 hours after the last thing
    it got from them, and for up to 3 days while something from them is
    still to buy, so a list sent early is still open the next morning
    (`Shopping.openList`). Meanwhile, as each of their messages arrives:
    - **Asked for in words, even as an answer:** "כן תביא תותים קפואים",
      "אין לבנה". "אין", "נגמר", "חסר", "צריך" add only groceries, or what
      was on their list before ("אין בעיה" doesn't).
    - **Short lines of things:** up to three words each, no question, not
      talk ("אז לא", "שניה", "אוהבת אותך"), and at least a third of them
      groceries or things they asked for before. One word alone that isn't
      a known grocery ("זיתים") goes to the model, as a sentence does
      (0.9.39).
    - **Not an answer** to the user's question of the last 2 minutes ("חלבון
      אפשר.." to "שניצל תירס? חלבון?").
    - **A sentence goes to the summary model** when the chat is summarized
      ("ואולי קצת יותר בננות ואז נוכל להוסיף לשייק"; `Shopping.fromSentences`).
      These are their messages that the rules took nothing from, more than
      a word long, and not answers. The model gets two questions: does it
      ask to buy something ("כן", by its probability), and what. Only things
      the message names go on. On the Mac (`ShoppingMacTest`), 12 of 12
      requests went on, and 22 of 24 other sentences stayed off. The two that
      went on were complaints about something bought ("החלב שקנית אתמול היה
      מקולקל"). Each goes in the day's trail file ("shopping, …'s
      sentences") by the message's time, not its words: the trail is kept
      two weeks, messages one.

    Tried on that morning's 27 messages (`ShoppingTest.aListStaysOpen`,
    `theModelIsAskedAboutSentences`): the rules put 6 of the 7 things on
    and nothing else, and the model is asked about one message, the
    bananas, which it puts on.
- **By hand:** a line, a line with commas, or a pasted list.
- **By voice:** "להוסיף בקול" on the tab, or "תוסיף לרשימה …" with the
  voice reminder. The summary model writes one thing per line ("חלב לחם
  ושתי חבילות ביצים" has no commas to go by), to confirm or fix.

The same thing twice is one item ("ביצים", "ביצים 2" and "שתי חבילות
ביצים"), in any number ("בננה 3" and "בננות", "עגבנייה" and "עגבניות"),
and after "עוד", "גם" or "קצת יותר" (`Shopping.stem`). Things that only
start the same stay apart ("תותים קפואים" and "תותים", "חלה" and "חלב").
The newer wording wins, but not without an amount over one with ("בננות"
leaves "בננה 3"). Crossing off matches the same way ("קניתי בננות").
Something bought and asked for again is
back on the list. The summary's notification says what was added
("לרשימת הקניות: חלב, לחם ועוד 27"); the list has no notifications of its
own. "לשלוח" shares what's left as text; bought items go after a day.

Tried on the emulator, with a WhatsApp-like notification: the real list
(29 items, 3 headlines), a cross-off, a request in a sentence through the
summary model, and "תוסיף לרשימה חלב לחם ושתי חבילות ביצים" by voice (8
seconds to the sheet).

**What isn't a shopping list** (0.9.39). The user's list had "ביטוח",
"בהצלחה לכולנו", "לקלוד", "בנים למיסים" and a school's schedule ("15:15-16:10
מפגש ג׳-ד׳") on it: a message of short lines was taken for a list, and
lone words while their list was open went on. Now a message of short lines
is a list for sure only if it asks for one ("תביא:", "צריך לקנות") or a
third of its lines are groceries; otherwise the model is asked whether it's
a list of things to buy, "not tasks, a message or a plan", and it goes on
only on yes (`Shopping.listAsked`). On the Mac (`ShoppingMacTest`): 4 of 4
lists, and the single words 5 of 5. Swiping an item away and tapping
"ביטול" put it back and took it away again: the row kept its swiped-away
state. Now it's back in place first, and the item returns where it was.

## Family members, and the groups about them

The user's family is their contacts marked as family — "אשתי", "בעלי", "בן/בת
הזוג", "אמא", "אבא", "הבת שלי", "הבן שלי", "אח", "אחות" (`Kind.family`) — and
those without a phone (a young child), added from "להוסיף" → "בן או בת משפחה
בלי טלפון": a name, who they are ("הבת שלי, כיתה ג׳2") and nicknames
("נועל׳ה"), listed among the contacts ("נועה · הבת שלי, כיתה ג׳2 · בלי
טלפון"). A family contact's settings say what they're called in messages
("איך קוראים ל… בהודעות", `ContactProfile.nicknames`; the contact's first
name to start with, unless it's "אמא" or "חיים שלי") and which groups are
about them. A group is linked to them on its page ("הקבוצה קשורה ל…") or in
theirs (`Family.kt`, `ui/FamilyScreen.kt`; `ContactProfile.family`, on the
group).

Until 21.10.2026 the family was a list of its own on the People tab, beside
the contacts ("if I defined a contact as my wife, the contact needs to be
marked as such, and we don't need a separate list"). A member of it whose
contact is followed became that contact (`Family.merge`): marked as what
their "מי זה?" said, if the contact wasn't marked as anything yet, with
their name as a nickname (so a sheet's "עופרי" is still theirs) and their
groups linked to the contact. The rest stayed, as members without a phone.

In a linked group, what names the family member is the user's, even in a
busy group set to "רק מה שנוגע אליי"; a request to the whole class ("כולם
להביא חולצה לבנה") stays everyone's (decided 15.10.2026).

- **How:** the group's summary is told who they are, but not asked whose
  things are. Told to write the child's name as whose a request is, the
  model didn't: "הורים של נועל׳ה, דני ותמר — חסר אישור" came out "דני ותמר:
  להחזיר אישור" (2 of 3). So the messages that mention them (by name or
  nickname, with Hebrew's prefixes: "לנועה") are asked about on their own,
  in a short question: what's asked of me or of her, to do, bring or answer
  (`Family.prompt`). Asked about a test group's messages (a pencil case
  left at a friend's, a missing permission slip, a playdate invitation): all
  three, 10 of 10 on the Mac, and 3 of 4 on the emulator (once without
  the playdate); nothing for "כל הכבוד לנועה".
- **The answer** replaces what the summary made of those messages: the
  user's reminders, with her name ("נועה: להחזיר אישור לטיול השנתי"). A date
  only if the messages have it (the model wrote today's for "מתי שנוח").
  Her name doesn't tie a reminder to an event ("לאסוף את הקלמר של נועה"
  isn't for "משחק של נועה אצל מירב").
- **A family contact:** what they write in a linked group counts as about
  them too ("אבא תביא לי מחר את הנעליים של הבלט", from עופרי in her dance
  group: "להביא את נעלי הבלט", 5 of 5 on the Mac). To the model, and in a
  task, they're called by their first nickname ("עופרי: …", not "עופרי
  פינחסי 🦄").
- **One without a phone:** their page has their groups, and what's open
  that names them, from every chat and call.
- **Cost:** a few seconds more for such a group's summary (6 on the
  emulator), only when a message mentions them.

## Only what you asked to know

For a chat where one thing matters, "מה להראות לך" on its "על X" screen has
"רק מה שביקשתי לדעת" (`ContactProfile.Show.ALERT`, `Watch.kt`; "רק התראה על
מה שחשוב לי" until 22.10.2026): the
user writes what, in "מה חשוב לך לדעת", in their own words: anything
("רק התראה על שיח אלים", "תודיע לי אם מישהו מחפש בייביסיטר", "רק כשמזכירים
את איתי"). It's chosen, never chosen for the user: words like these get
"רצית רק את מה שנאמר על זה? לבחור ׳רק מה שביקשתי לדעת׳" under the field. Until
17.10.2026 they chose it by themselves, unseen, and a chat went quiet
without the user knowing why; a profile saved before keeps what its words
chose. "בלי התראות" or "לא להזכיר כלום" in "על מה להזכיר לך" means no
reminders, for any choice, and "מה יגיע אליך" says so.

- **The chat isn't summarized:** the summary model is asked, on its own,
  which of the messages, numbered, are about what was asked. Those messages,
  quoted as written, are the summary, on their page. Nothing else is kept:
  no reminders, events or details. A long chat is asked about in parts.
- **Not notified** (22.10.2026): until then "מה שביקשת לדעת" came as a
  notification of its own, and with a broad topic ("הבית, הילדים, קניות
  ותוכניות משותפות", a wife's preset focus) every call was one: a summary
  by another name. Only tasks and events created are notified, and
  reminders. The person's page says what this mode leaves out ("רק מה
  שנאמר על ״…״, בלי תזכורות").
- **Why this way:** first tried on הגשש העצל (15.10.2026). Asked as part of
  the summary ("focus on…"), the model left some messages out, and the
  invitations still became events and notifications. Asked to copy the
  messages, it dropped one of four when they came twice (8 of 8). Asked for
  their numbers: on a 15-message neighbourhood group, six unrelated requests
  (an item for sale, payments, a child's name, a strike, violent talk, a
  babysitter), 4 runs each: every message found, nothing unrelated ("אתה
  הורג אותי" wasn't taken for violence); and nothing at all where there was
  nothing. A few seconds a chat.
- **Calls** with someone shown this way: summarized as usual, without
  reminders, with what was asked about on top.

## Bringing in what was said before

Adding someone used to start from their next message, so the message that
made you add them was lost. Now, right after adding someone (after "מי X
בשבילך?"), a sheet asks how far back to go: היום, שבוע or חודש (a month at
most). It shows what there is from then, and "להביא ולסכם" transcribes and
summarizes it in the background, with reminders, like new calls and
messages (`CatchUp.kt`, `ui/CatchUp.kt`).

It's done gently, after anything new: 25 calls brought in at full speed
kept an S25 Ultra scorching hot for two hours (14.10.2026). So what's
brought in from before (`Jobs.background`), and what waited for the models
to download (`Backlog`), runs on a quarter of the cores instead of three
quarters: 2 threads instead of 6 on the S25 Ultra (`Device.gentle`), with a minute's pause after each call or chat (none where Whisper is on
the NPU, 0.9.43), and
waits while the phone is warm (`Device.hot`: Android's "moderate" thermal
status, or the battery at 41°C; until 0.9.42 its "light" status and 39°C,
which kept the backlog waiting at a 40°C surface that didn't feel hot) for
up to 20 minutes at a time. A new call or message
meanwhile goes first, and hurries the one from before: jobs run one at a
time, and at 2 threads one can take minutes (a picture took 5, 15.10.2026),
so it finishes at full speed (`TranscribeService.hurry`). Only that work is
held back: a voice reminder meanwhile gets full speed (`Device.gentleThread`).
In power saving, everything gets the quarter, new work and voice reminders
too (`Device.powerSaving`), from the next piece of work once it's turned on.
None of this is told as heat or going slowly (0.9.40): "הסיכומים יגיעו
בהדרגה". "לסכם מחדש" isn't gentle: the user is waiting for it. The same sheet is on each
person's page (⋮ → "להביא שיחות והודעות קודמות"), and on the last page of
first start for the people chosen there.

- **Calls:** their recordings from the period that weren't transcribed.
- **SMS:** the phone's own SMS, both ways (`SmsInbox.kt`, `READ_SMS`). A
  person's SMS are found by the number picked from the contacts (the app
  doesn't read the contacts), so the sheet offers to pick them if it isn't
  known. A service's are found by its sender name.
- **WhatsApp, read directly:** asked of WhatsApp when you bring them in,
  for the period chosen (`WhatsAppLink.fetchHistory`, below). The sheet
  doesn't count them beforehand. Right after linking, WhatsApp hasn't sent
  its chats yet; then the request is kept and made once their chat arrives
  (`WhatsAppLink.fetchLater`).
- **Nothing is kept for this.** Messages of chats you don't follow aren't
  kept at all, only their names, to offer in "להוסיף". (An earlier version
  kept them 30 days; what it kept is deleted on the first start of this
  one, `People.dropKeptMessages`.) So from notifications, WhatsApp's past
  comes only from an export, and SMS only from the phone's SMS.
- **WhatsApp from notifications, or from before linking:** export the chat from WhatsApp
  (⋮ → More → Export chat, with media to include voice messages) and share
  it to IFocus (`ChatImport.kt`, `WhatsAppExport.kt`). The app reads the
  text file, a .zip, or the files shared together, in the date formats
  Android and iPhone use. It asks whose chat it is and how far back, then
  adds the messages, transcribes the voice messages, reads the pictures, and
  summarizes.

What's already saved isn't added twice. The same SMS seen in its
notification and in the phone's SMS counts once (within 10 minutes). Earlier
messages get their own summary, up to the first one there was. A reminder
for a day already gone isn't added (`Chats.merge`). An event already saved
in the chat, said again in other words, isn't added either: at the same
time, or, not both with a time, on the same day with one saying all the
other does (a class group's "מפגש גיבוש ראשון, כיתה ח'3" and, a day later,
its "פיקניק משפחות", both Friday at 11:00: two events until 21.10.2026).
The saved one stays, and takes the new words only if they say all it did
and more ("מסיבת סיום" → "מסיבת סיום אצל דנה").

**Tested** on an Android 15 emulator, without Gemma, so summaries waited:
- A sender's SMS found in the phone's SMS once its notification was gone,
  and brought in.
- A WhatsApp export shared into the app: 6 messages, "אני" for the user's
  own.

Summaries of brought-in messages use the same summarizer as new ones; they
weren't run here.

## WhatsApp as a linked device

WhatsApp's notifications miss a lot: the user's own replies, messages that
came while the chat was open, and muted chats. They also don't carry voice
messages or pictures, which are then looked for among WhatsApp's files.
So the app can also be linked to WhatsApp the way WhatsApp Web is
(`WhatsAppLink.kt`). It uses [whatsmeow](https://github.com/tulir/whatsmeow),
a Go library for WhatsApp's linked-device protocol. It's in `whatsapp/`,
bound for Android with gomobile (`whatsapp/build.sh`, run by Gradle).

**Notifications or directly: the user chooses.** בקרוב offers it ("שנקרא גם
את מה שענית בוואטסאפ? לחבר") until it's linked or turned down, and Settings
→ וואטסאפ can switch at any time
(`Settings.whatsAppDirect`, `WhatsAppLink.setDirect`). Notifications are the
default, and work as before. Choosing "ישירות מוואטסאפ" the first time links
WhatsApp. Switching back to notifications keeps the link, disconnected, so
switching to direct again needs no new code. Then what came in between
arrives from WhatsApp. Messages already saved from their notifications
aren't saved twice (`Chats.fresh`), while the user's own replies, which
notifications never showed, are added. "לנתק את וואטסאפ" removes the link
altogether.

**Linking.** The user types their number. The app gets
a pairing code from WhatsApp (`Wa.pairCode`), shows it with one button,
"להעתיק את הקוד ולפתוח את וואטסאפ", and the way to where it goes, in
WhatsApp's own Hebrew words (read from WhatsApp 2.26): ⋮ → "מכשירים
מקושרים" → "קישור מכשיר" → "קישור באמצעות מספר הטלפון במקום זאת". WhatsApp
may also show a notification, "יש להזין קוד כדי לקשר מכשיר חדש", that
leads there. QR codes don't work here: the app runs on the same phone as
WhatsApp. The code is good for about two minutes, and "קוד חדש" gets
another. The app then appears in WhatsApp's "Linked devices". Opening
WhatsApp needs it named in the manifest (`<queries>`): since Android 11,
other apps are hidden from an app otherwise, and the button did nothing.

**Once linked:**
- Every message of the people followed is saved, both sides, with the
  sender's name as saved on the phone. The summary is told it has the
  whole conversation (`ChatMessage.linked`), not only what came as
  notifications.
- Voice messages, pictures and PDFs are fetched from WhatsApp
  (`downloadPending`). They no longer need All files access or matching to
  WhatsApp's files. A document the app can't read is marked so. A
  document's caption becomes a message of its own, since the summary reads a
  document by its text.
- Replies carry what they answer ("כן [בתגובה ל: …]"). Polls, WhatsApp
  events, locations and contact cards become a line of text. Reactions,
  stickers, edits and deletions are skipped, so an edited message keeps its
  first wording.
- WhatsApp's notifications are no longer read for messages. They only wake
  the link, and still hide the notifications of chats followed "quietly". SMS
  are read from notifications as before.
- Chats are matched to the people followed by name, or by the number
  picked from the contacts. Chats seen this way, but not followed, are
  offered in "להוסיף" as before.

**History, on request.** Nothing of the past is kept. When you add someone
and choose how far back to bring in, the app asks the phone for their
messages then (`whatsapp/history.go`, `FetchHistory`). It asks first for
the chat's newest message, then for 50 at a time before it, until the
period is covered. WhatsApp gives history only from a message it knows, so
for each chat the app keeps its newest message's key: an id and a time,
with no content (`anchors.json`). It also keeps the chat's id, name and
number, to find a person's chat. The history WhatsApp sends when the app
is linked is downloaded only to learn these. Its messages aren't kept.
The phone has to be online. A chat with no message since linking, and none
in what WhatsApp sent then, can't be asked for: the sheet says so and
offers an export.

**The connection.** It runs in the app's process, which notification access
keeps alive. The app doesn't send messages or read receipts, and doesn't
appear online. Appearing online would stop the phone's notifications, and
the app uses those to wake the link. A WhatsApp notification connects it if
the phone dropped the connection, and keeps the phone awake for a minute
while what came arrives. `WhatsAppJob` checks the link every 15 minutes
when there's a network. What came while it was disconnected arrives on
reconnecting, because WhatsApp keeps it for linked devices.

**When it stops.** The link can stop if WhatsApp unlinks the app (from the
phone, or after a long time offline), refuses the connection for a while,
or the bundled whatsmeow gets too old. In each case the app goes back to
reading notifications. It tells the user once a day, and shows "וואטסאפ
מקושר" under "לתקן" (`Health.Item.WHATSAPP_LINK`). After a temporary ban,
it unlinks itself. Settings → וואטסאפ → "לנתק" unlinks, and "delete all the
data" unlinks too.

**Risks, told to the user before linking.** This isn't an official
WhatsApp API. WhatsApp can drop the link, and it has temporarily banned
accounts that use unofficial clients. The setup screen says so in a
sentence, and linking is optional.

**Tested:**
- In Go: message conversion, against whatsmeow's own types
  (`whatsapp/events_test.go`).
- In Kotlin: the app's side (`WhatsAppLinkTest`).
- The AAR builds and the app compiles with it.

Linking a real account works, on the S25 (Android 16). A first attempt
failed: a number written as "+972 0…" kept its 0, so the code was for
another number. That's fixed, and the code screen now shows the number.

Not yet tried:
- asking a real phone for history;
- how long the connection lasts in the background.

**Not done yet:** applying edits and deletions.

## Pictures, videos and invitations

Pictures and PDFs (an invitation, a schedule) are read by Gemma's vision
part, and their text goes into the summary like a message (`ImageReader`).

**Fixed: no picture had been read.** llama.cpp b11429 added `text_len` to
`mtmd_input_text`. The engine (`../android/llama/src/main/cpp/llama_jni.cpp`,
shared with Call Transcripts) still set the struct's fields by position, so
the prompt went in 1 character long and no picture marker was found ("number
of media markers in text (0)…"). The fields are now set by name. Pictures
and documents that failed are read again, once, on the first start of this
version, and the summaries they were in are written again
(`Chats.retryUnreadable`).

**Short videos** (up to 10 seconds, `Chats.MAX_VIDEO_SECONDS`) from the
people followed are watched too:
- what's said in them is transcribed by the same Hebrew Whisper model as
  voice messages;
- their middle frame is read like a picture: its text, or what it shows;
- both go into the summary as one line ("[סרטון] נשמע בו: … רואים בו: …"),
  and the messages page shows the frame with both;
- read directly, they're fetched from WhatsApp; from notifications, they're
  matched to the files WhatsApp saves, by time, as pictures are;
- longer ones are marked "not watched" and aren't fetched or copied.

On an S25 Ultra, one should take about 1.5 minutes in the background:
- ~10–15 s to listen (Whisper always works on 30 s);
- ~60–70 s to read the frame (the invitation took 50 s to encode and 11 s
  to decode).

Videos in a chat export are still text only.

**Invitations.** The prompt now says how to handle an invitation:
- the event, with whose it is and where;
- what guests are asked to do or bring is mine, each on its own line (in a
  group, everyone's: see "Whose a reminder is" below);
- what the hosts will do is theirs;
- a request for only some guests ("anyone with allergies…") isn't a reminder;
- each reminder says what it's for.

A reminder for something to do for the event, set at the event's time, now
comes with the event's own reminder: that morning, or the evening before an
early one (`Chats.forEvents`). Dates written with a month's name ("24
באוקטובר", "October 24") get their date written next to them, as numeric
ones do. A time written after a comma ("2026-10-24, 10:00") is no longer
lost.

**Tried** with llama.cpp on the Mac, same Gemma file, on a sample pool-party
invitation (`ChatsTest.writeInvitationPrompt`, `INVITE_PROMPT_OUT`):

| | Old prompt | New prompt |
|---|---|---|
| RSVP made mine | every run | every run |
| Each reminder says what it's for | no | yes |
| "Bring swimsuits" made a reminder | 0 of 5 runs | 2 of 8 runs |
| Allergies request left out | 0 runs | 0 runs |

E4B doesn't follow the allergies rule. Such a reminder can be removed by
hand.

## Documents, Google links, and sharing into the app

Since 18.10.2026 the app reads three more kinds of things:

**Word, Excel and PowerPoint files** (docx, xlsx, pptx), and text and CSV
files, read on the phone without a model (`Documents.kt`). The Office formats
are zipped XML.
- A table comes out a row per line, cells between " | ".
- Excel's dates (numbers with a date format) come out as "20.10.2026", and
  the summary writes the full date next to them, as it does in messages.
- Every tab that isn't hidden is read.
- Old binary files (doc, xls, ppt) aren't read; they're marked "אפשר לקרוא
  רק תמונות, PDF וקובצי Word, Excel ו-PowerPoint".
- They're read when sent in WhatsApp (from notifications, read directly, or
  in an export), or shared into the app.

**Google Docs, Sheets and Slides linked in a message**, and files on Google
Drive (`Links.kt`). They're opened when the chat is summarized, if anyone
with the link may open them:
- Google sends the document as a file, without signing in: a sheet as
  Excel (every tab), a doc or slides as text, a Drive file as itself.
- Nothing of the user's leaves the phone, only the request for that document.
- A document shared only with people by name needs their Google account.
  It's marked so, with how to send a copy into the app instead.
- Settings → פרטיות → "לפתוח קישורים למסמכים של Google" turns it off.
- "לסכם מחדש" opens them again, so a sheet that was filled in since is read
  as it is now.

**A sheet in a summary: only the family's rows.** Tried with llama.cpp on the
Mac, on a class group whose committee shared a month of נשק וסע turns (22
rows, נועה in two):
- Given the whole sheet, Gemma made every row an event (22 of them) and gave
  the user a turn that wasn't theirs.
- Given its first 10 rows, said to be others', it made those 10 events.
- Given only the rows naming the user or their family (with the tab's name
  and its headings), it made the two right events, on both runs. These are
  the user's name (from "הקול שלך"), and the family members the group is
  linked to, or all of them (`Documents.sheetPart`).
- When no row names them, only the headings go in, with how many rows there
  are. The summary then says the family isn't in it, and makes no events.

Other documents go in whole, a line at a time, up to 4,000 characters. A
longer one keeps its lines that name the family, then its beginning
(`Documents.condense`).

**Sharing into the app.** A picture, a PDF, a Word, Excel or PowerPoint file,
a link or some text can be shared into IFocus from any app
(`SharedFiles.kt`, `SharedFileSheet`). Examples: an attachment from Gmail, a
file from Drive or Files, a Google doc sent as a PDF ("שליחת עותק"), or a link
from the browser.
- The sheet asks whose it is: a person or a group, followed or new.
- It's kept in their chat as theirs, read, and summarized with their
  messages. Something the user sends themselves is only background to a
  summary, so it isn't kept as the user's.
- Text that isn't a WhatsApp chat goes there too, after the export check.

Tried on the emulator:
- A message with a public sheet's link: the sheet was opened, and only the
  linked family member's row went into the summary.
- A shared Word file about a class trip: the trip became an event (4.11,
  08:00), and the signed form a reminder (by 30.10).
- A shared Slides link was opened and read.
- A link to a document that doesn't exist was marked "המסמך לא נמצא — אולי
  נמחק".

## Signing up in a shared sheet

A sign-up sheet linked in a chat — turns on dates (נשק וסע), things to bring
to a party, roles — can be signed up in from the app (`SignUps.kt`,
`ui/SignUpSheet.kt`):
- **Finding where to sign up.** In the sheet as Excel gives it
  (`Documents.grids`, cell by cell, with merged cells), the columns for
  names are found by their headings ("מי מביא", "שם", "הורה מלווה"; in a
  sheet of dates, any heading that isn't the date's, a weekday's, a time's
  or a note's). A row is what its date says, or its first column's words
  with the rest ("עוגה · 2"). Its empty, unmerged name cells are free. A
  layout without such columns (names across the top, marks) finds nothing,
  and the sheet is offered to open instead.
- **Offered** on the chat's page ("אפשר להירשם בגיליון ״…״: 14 מקומות
  פנויים"), under the link on the messages page, and in the notification of
  the summary that brought it ("להירשם"). With the family down in it
  already, it says for what ("כבר רשומים: עופרי — 2 מיץ תפוחים…"), and is
  offered all the same: until 21.10.2026 it wasn't, and a group asking
  for more food to be signed up for went unseen.
- **Picking.** The free rows, with who else is down on each, and, on a
  date, what the user already has that day; what will be written (the
  child's name with the family name, in a group about one child; else the
  user's), editable; where it goes.
- **"לרשום"** asks Google for the permission the first time with each sheet
  (`GoogleAccess.pick`, Google Play services: Drive's per-file scope, and
  Google's own picker showing that sheet for the user to pick — a sheet
  shared by link and never opened shows up too; the token stays on the
  phone, and the phone remembers which sheets are covered). The cell is read,
  written only if it's empty, and read back (`GoogleSheets`). Someone faster
  is reported, and the list is read again. A turn on a date becomes an
  event, reminded of the evening before; anything else a task. "לבטל" clears
  the cell only if it still holds what was written.
- **Without the permission** (refused, a user Google doesn't allow yet, an
  account the sheet doesn't let edit), "לפתוח את הגיליון ולכתוב בעצמי"
  copies the name and opens the sheet.
- **In step with the sheet** (24.10.2026: the offer was stale — shown after
  signing up by hand or after the dates, and gone for good after signing up
  here and taking it out of the sheet). The sheet is read again when the
  home page or the person's page opens (if older than two minutes) and
  after a summary (hourly) (`Links.refreshSignUps`: `MediaNote.free`,
  `mine`, `checked`; a sheet read last as not one to sign up in, daily).
  The offer (`Links.offered`, `offer`) shows on home and on the chat's
  page while the sheet has free rows, for 90 days, one line per sheet,
  until a turn is taken here (`ChatTask.signUp`) or "להתעלם"
  (`MediaNote.ignored`; the messages page's button stays); the family's
  rows, if down in it by hand, are said on the line (`SignUps.ours`: a
  name as the whole cell, with the user's last name, an initial or "של" —
  not "נועה כהן"). A sheet to sign up in is told of once, in a
  notification of its own when the summary created nothing, else as a line
  in the summary's (`MediaNote.notified`; "להירשם" opens the sheet,
  `MainActivity.EXTRA_SIGN_UP`): the one exception to "created tasks and
  events only". The event or task a sign-up makes remembers its
  cell (`ChatTask.signUp`, `SignUps.Registration`), and the turn is one
  thing here and in the sheet: "שינוי מועד האירוע" offers the sheet's free
  rows and moves the registration (the same event, `SignUps.moved`),
  "מחיקה" clears the cell too, and the name moved to another row or
  cleared by hand in the sheet moves or removes the event at the next read
  (`SignUps.trace`).
- Settings → פרטיות shows the account, with "לנתק", which takes the
  permission back from Google too.

What's needed from Google, and while it's in testing: PLAY.md, "Google
sign-in". Tried on the emulator up to Google's screen, with a sheet of
November's turns: 14 free days, who's with whom, a clash with a saved event.
Not tried yet: writing, which needs the console set up.

## Events in your calendar

Events can go into the user's calendar by themselves (`CalendarSync.kt`),
through the phone's calendar. Google Calendar syncs them on its own: no
Google sign-in, no Google review. Samsung's calendar works the same.
- **Per person or group:** their settings, "להוסיף אירועים ליומן"
  (`ContactProfile.calendar`). The first time, Android asks for the
  calendar; then the calendar picked last, or the only one, or a choice.
  Turned on, their events from today on go in; "מה יגיע אליך" says so.
- **Which calendar:** every calendar on the phone the user can add to, by
  account (`ui/CalendarPicker.kt`): a work account's apart from the personal
  one, a family calendar shared with them, the phone's own marked as not
  synced. An account's main calendar, which Google names by the address,
  shows as "היומן הראשי". Each person or group can have their own; Settings
  → יומן holds the one picked last.
- **One at a time:** an event's "להוסיף ליומן" adds it to that calendar
  directly (without one picked yet, the calendar app's own screen, as
  before); "להסיר מהיומן" takes it out, for good.
- **Kept in sync:** each entry made is remembered with its event. After
  every change of a chat's events (`Reminders.sync`), an entry is changed
  when its event moves or is renamed, and deleted when it's cancelled,
  done or deleted in the app. An entry the user deleted in the calendar
  isn't made again. Turning a person off stops adding; what was added keeps
  following.
- **No alerts on the entries:** the app reminds already.
- All-day events are all-day in the calendar; one at an hour lasts an hour.
  The description says where it came from ("מ-IFocus · הורי כיתה ג׳2").

Tried on the emulator, with three calendars in two accounts: switching
רונית on added her 2 coming events to "משפחה"; moving one in the app moved
its entry; deleting one deleted it; one deleted in the calendar wasn't
made again when its event moved.

## Whose a reminder is, and what goes with an event

From a bug list on 14.10.2026, each traced on the phone's own data
(`BUGS.md`) and tried with llama.cpp on the Mac on the prompts the app
writes for it (`PhonePromptsTest`, `PHONE_PROMPTS`):
- **Whose:** "מי" is whoever will do it. In a call, the owner's lines are
  labelled "אני", as in messages; someone who says "I'll do it" is
  themselves, by name; what I asked someone to do is theirs.
- **What I sent** (a picture of tasks for my wife) isn't a reminder of mine:
  the prompt says so, and `Chats.withoutSent` drops what the model takes
  from it anyway: a reminder whose words come from a picture or document I
  sent, and my own reminders whose words come from my messages rather than
  the others'. Counted by the words that say which thing it is, not what
  kind ("אירוע", "משימה": my wife uses them too, 22.10.2026). An event
  stays, from 22.10.2026: an invitation I forward is an event for both of
  us; one made twice is caught below.
- **What I said on a call** (asking someone, or saying something needs
  doing) is background too, not mine to do (17.10.2026): the prompt says
  so, and `Chats.withoutSaid` drops my reminders whose words come from my
  own lines rather than the other side's. It needs to know which speaker is
  me, from my voice (`MyVoice`): one more reason first start asks for it.
  An event agreed on stays: it's both sides'.
- **In a group,** a reminder is mine only if it was addressed to me; a
  request to the whole group is "כולם", listed with others' and never rung.
- **Conditions and options** ("if you can't come, cancel or change the
  appointment") aren't reminders.
- **With an event:** a reminder due on an event's day, or one that names it
  (undated, and not something done before it, like signing up), goes with
  the event (`Chats.eventFor`, `ChatTask.of`): it's listed in the event's row
  and notification, has no alarm of its own, and is cancelled with it.
  Reminders saved before are linked when read.
- **"אין" in a sentence** ("אין אירועים שנקבעו בשיחה") is nothing, not a
  reminder or a detail.
- **Hebrew only:** summaries can't have letters of other scripts: the
  engine rules out the vocabulary's tokens with them (`nativeSetHebrewOnly`;
  since 15.10.2026 for reading pictures too). Gemma had put Arabic words in ("מواعד רכבת").
- **A weekday after its date** ("25/10/2026, יום א'") is that date, not the
  next such day.
- **A conversation** is summarized after a minute of quiet, with a person
  or a group (0.9.39; from 22.10.2026 it was 5 minutes with a person and
  30 with a group, before that an hour for both), or 3 hours after its
  first new message. What came just before is read with it: see "A
  conversation summarized as it goes".

## Why an item was made, and one event, not three

Asked for on 22.10.2026, when a wedding's Save the Date, forwarded to a
wife twice as pictures (the second read badly), came out as two events
beside the user's own entry for it. Every task and event now keeps:
- **why**: the model's few words on its line ("| למה: הזמנה בתמונה";
  `Chats.whyOf`), with or without the label, as Gemma writes it either way;
- **its sources**: the messages sharing the most words with it and its
  reason, a picture or document by what was read in it, a voice message by
  its transcript (`Chats.withSources`), as "who: what they wrote", up to
  three.
"מה יצר את האירוע?" on an item's sheet shows them, with a way to the
messages themselves.

Then, before anything is saved, the events a summary proposes are set
beside the events already saved on the same day, anyone's and the user's
own, each with its source, and the summary model is asked which are the
same and for one merged line per group, with the fullest name and time
(`Dedup`). A proposed event the same as a saved one isn't made: the saved
one takes the time or fuller name it lacked (not a name the user wrote),
and the sources. Proposed ones the same as each other become one. What
this summary writes anew is left out of the comparison (`Chats.merge`
replaces it). `Chats.merge`'s word rule still runs first; this is for what
no word rule can see: on the Mac's Gemma the three weddings came out as
one, "חתונה של הדר וטל בטבת | 2026-12-23 20:00", every run, and a dinner
that day stayed apart. The model listed the odd one out too, once in
three: a group of one is no group. Asked at temperature 0, so the same
events get the same answer every time. A proposed event the model left
out of every group, on a day with saved events, is asked about on its own
("האם זה אותו אירוע? כן או לא"): on the emulator, one run of three made two
events of the two pictures and grouped only one with the user's own; the
other ("אירוע חגיגי של הדוד", from the badly read picture) is a "כן" on
its own, as on the Mac, where a dinner and a birthday that day are "לא".

## Bookings are events, and only what a service asks is a task

Asked for on 25.10.2026, after three wrong summaries on the S25:
- **A school flyer** (a picture in a class group): the carnival's date,
  30.10, was read right, but the vision part read the line "ההכנסות לטובת
  מסיבת סיום שכבת ו'" as "מסיבת סיום שבת!". `Chats.annotateDates` took the
  bare "שבת" for next Saturday and wrote "[2026-10-31]" after it, and the
  model made an event of it that day, beside the carnival another group
  had saved for the 30th. "שבת" is now a day only as one: "בשבת", "השבת",
  "ביום שבת", "עד שבת", "במוצאי שבת", or followed by "הקרובה", "בבוקר"
  and the like; not in "שבת שלום", "לשבת" (to sit) or a name.
- **An Airbnb booking's email**: its dates were "31 דצמ׳ 2026 – 1 ינו׳
  2027", which no rule read, so the stay ("שהייה בירושלים") was saved as a
  task with no date, and two of the email's buttons ("שליחת הזמנה
  לאורחים", "הצגת פרטים נוספים") became tasks too. Short month names
  ("דצמ׳", "אוק'") are dates now; an event's date range gives its start,
  a reminder's still its end (what it's due by); and Gmail's text loses
  the invisible padding after the subject (`Mail.clean`: hundreds of
  joiners and soft hyphens, in every summary of the email).
- **Google's email** that a child signed in to an app, saying nothing
  needs doing, gave "לפנות ל-CodeSandbox" and "לבדוק את הגדרות החשבון".

The summary prompt now says, in general terms (asked for: no kinds of
services or of actions in it), that an appointment or a booking for a
given time is an event at that time, from an organisation too; that an
event of several days is one line, start to end (Airbnb's check-out was a
second event); and that a message's links, buttons and options aren't
reminders. A service's reminders are "only what the message asks me to
do", without "all of them, even small ones", which is for people.

That wasn't enough on its own: on the Mac's Gemma the buttons were still
reminders every run. So a service's reminders are then asked about once
more (`ServiceTasks`), the user's approach: when the message sets an event,
whether each is needed for it, so that something in it goes wrong if it
isn't done; otherwise, whether the message asks it, so that something goes
wrong if it isn't. Events, and a reminder at the very time of one (done
for it), aren't asked about. On ten service messages (Airbnb, Google, a
hotel, a clinic, a dentist, the post office, the electric company, a
school, the licensing office, a credit card), each reminder asked about
alone and with the others, 3 answers of 40 were wrong at temperature 0.
End to end, three runs each: the Airbnb email is one event, the stay from
31.12, with no tasks in two runs and "לשלוח הזמנה לאורחים" in the third;
Google's gives no tasks; a hotel's SMS is one stay, without "לנהל את
ההזמנה"; a clinic's and a dentist's appointments are events and keep
"להביא הפניה", "להשיב 1 לאישור" and "לא לאכול שעתיים לפני". "להשיב 0
לביטול" is still kept, as before. The flyer makes one event, on the 30th
at 11:45.

What was saved before stays as it was: "לסכם מחדש" on those messages
writes it again.

## Cancellations and changes

When a chat is summarized, its open reminders and events are listed in the
input, numbered ("1. יום הולדת לאליזה ושי | 2026-10-16 17:00",
`Chats.openItems`). The model is asked which of them the messages cancel or
move, in a section of its own: "- בוטל: 2", "- זז: 1 | 2026-10-18 17:00"
(`Chats.parseChanges`). The app then applies it (`Chats.applyChanges`):
- **Moved:** the item gets its new time, and its alarm is set again.
- **Cancelled:** the item is marked done and cancelled, and its alarm goes. It
  stays struck through in the done list, tagged "לא מתקיים". "מתקיים בכל
  זאת" brings it back.
- **The summary's notification** says what changed: "לא מתקיים: …", "זז: … ·
  יום ראשון 18.10".

There are three guards:
- a cancellation is applied only if the messages say one ("בוטל", "ביטול",
  "לא מתקיים", "cancel");
- a move needs a new time, different from the old one;
- a number that isn't on the list is ignored.

The model also lists a changed item again as new, so the summary's new items
drop anything matching what it changed (`Chats.withoutChanged`). A service's
SMS that cancels or moves an appointment is read even without a date
(`Sms.worthReading`). Calls work the same way: their summary gets the
person's list, and a cancellation counts only if the call's words say one.

**Since 0.9.39** (`SavedChanges.kt`), with a conversation summarized in
parts a minute apart:
- **A cancellation in other words** ("עזוב את החלב, אני כבר קניתי, אין
  צורך") is asked about rather than dropped: "is it said here that … is
  cancelled, or no longer needed?", kept at P("כן") ≥ 0.5 (0.96 there).
  With a cancel word, as before, nothing is asked. The prompt now asks for
  "בוטל" for what's no longer needed too (done already, or let go), and not
  to write a reminder about it.
- **A change line under another heading** ("- בוטל: 1" among the
  reminders) counts, if it's the whole line.
- **Listed again at another time:** a saved item from the earlier part that
  the summary lists again, in the same words or one saying all the other
  does (`Chats.alike`), at a time the new messages say (the new date, or the
  new hour), is moved. The model often gives the wrong number, or no
  changes section at all, but lists the item again at its new time.

**Tried** with llama.cpp and the same Gemma file, 3 runs each:
- a class group's birthday moved to 18/10: "זז: 1 | 2026-10-18 17:00" every
  time;
- a clinic's SMS cancelling an appointment: "בוטל: 1" every time. In 2 of the
  runs the appointment was also listed as a new event at its old time, which
  is why new items that match a change are dropped.

## Personal details ("כדאי לזכור")

The tracking goes beyond requests. Each summary has a fourth section,
**לזכור**: personal details about the people in the conversation that are
worth remembering a month from now. That covers likes and dislikes, things
they saw and wanted (gift ideas), sizes, hobbies, what's on their mind, and
important dates and people.

These details are kept per person (`Chat.notes`, `PersonNote`):
- A call that is summarized again replaces its own details.
- A detail already there in other words is dropped (`Chats.sameNote`).
- Group chats get none, since there's no one subject.
- They are shown on the person's page and on the call or WhatsApp summary
  they came from. Each can be removed, with undo, and the user can add their
  own ("מידה M").

The prompt (`Summarizer.NOTES_HE`) was tried with llama.cpp on the Mac, using
the same Gemma file, on a sample call with a wife:
- The first wording left out the scarf she saw and liked, a gift idea, and
  "tired of sushi". Adding "even ones said in passing" and examples in
  brackets kept both, in each run.
- On the existing sample WhatsApp chat with an accountant, the reminders came
  out the same as before. Its "לזכור" picked up "his son started university".

To try prompt changes:
1. `CALL_PROMPT_OUT=… PROMPT_OUT=… ./gradlew :app:testReleaseUnitTest`
   writes the prompts (`ChatsTest`).
2. Give them to `llama-server` with `enable_thinking: false`, as the app does.

## The summary model and its pictures part

Gemma 4 E4B, in Unsloth's 4.2GB build (`gemma-4-E4B-it-qat-UD-Q4_K_XL.gguf`).
It's made from the same quantization-aware weights as Google's own 5.15GB
Q4_0 file, which the app used until 15.10.2026. The download is pinned to
the revision that was tested.

**Tried** on the phone's own data: the prompts the app wrote for 10 chat
summaries and 8 calls (`PhonePromptsTest`), 3 runs each, scored blind
against a reference written from each input.

| | Size | Score /10 | Replies with a serious error | S25 reading / writing, tok/s |
|---|---|---|---|---|
| Google's Q4_0 (before) | 5.15GB | 5.7 | 23/54 | 77–86 / 14–16 |
| **Unsloth UD-Q4_K_XL (now)** | 4.2GB | 6.0 | 18/54 | 77 / 16 |
| Qwen3.5-4B Q4_K_M | 2.7GB | 3.6 | 38/54 | 45 / 16 |

- **The 3.2GB build** (Unsloth UD-Q2_K_XL) loops and drops the summary.
- **Gemma 4 E2B**, with or without thinking, made far more wrong reminders
  and events. Thinking also made each summary about twice as slow.
- **The 4.2GB build** reads pictures as well as Google's file did.

**The pictures part** is llama.cpp's 8-bit build (`ggml-org`,
`mmproj-gemma-4-E4B-it-Q8_0.gguf`), 560MB instead of Google's 0.99GB, also
pinned. It was tried on the phone's 8 pictures, 2 runs each:
- It read the same dates and times: the birthday invitation, the Razi
  Studio flyer.
- It got stuck repeating on long Hebrew documents as often as Google's
  file: 3 of 16 runs each.
- It put Arabic letters in Hebrew words ("בوعيت"). So reading pictures now
  rules out letters of other scripts too, as summaries do; with that, the
  same words came out right in Hebrew.
- On the S25, it encodes a picture in about 20s instead of 140–160s (with
  `llama-mtmd-cli`, 6 threads). A picture went from about 3 minutes to
  under 40 seconds.

**Memory**, as measured on a tester's S24 and the S25 Ultra (17.10.2026,
ROADMAP.md §8):
- **Kept loaded until memory is needed.** After a job, the summary model
  stays loaded, without the service or its notification. While it's idle,
  the app checks free memory every 5 seconds and frees it under 1.5GB
  (`SummaryModel`, `Device.memoryLow`). Since Android 14, apps aren't told
  that memory is running low. Loading takes 5–12s on the S25 Ultra.
- **Some of its layers, on 8GB phones.** llama.cpp copies the model's 42
  layers into the CPU's own layout as it loads: about 2.5GB that Android
  can't drop. A tester's S24 lost its wallpaper and home screen during
  summaries that way (BUGS.md, bug 24). On a phone with under 9GB (an 8GB
  S24 reports about 7.5), only as many are copied as free memory allows, up
  to 28 (`Device.layersToCopy`, `LlamaLib.nativeLoadCopying`). The rest are
  read from the file, which Android can drop and read again. With 28, the
  S24 killed nothing on screen and read chats twice as fast. The S25 Ultra
  (reporting 11.4GB) copies all 42.
- **Threads.** The summary model, also when reading pictures, uses half
  the cores (`Device.summaryThreads`): 5 on the S24, 4 on the S25 Ultra.
  Whisper keeps three quarters (`Device.threads`).
- **Not both models on a tight phone.** On a phone with under 9GB, or with
  under 1.5GB free, the summary model is freed before the speech model
  loads (`Pipeline.openWhisper`, `Device.memoryTight`). The speech model is
  freed right after each use, since it loads in 1–2 seconds.

**On a phone that has the earlier files** (updated from Google Play):
- The app keeps using them, with no "מכינים…" card.
- The new ones download in the background, starting right after the update
  (`BootReceiver`), over Wi-Fi only even if mobile data was allowed for the
  first download.
- Each old file is deleted once its replacement is in and the right size
  (`Models.replaced`).

## The NPU (0.9.38)

On a Snapdragon 8 Gen 3, 8 Elite or 8 Elite Gen 5, Gemma and Whisper's
encoder run on the phone's NPU, Qualcomm's Hexagon (`Npu.kt`). Elsewhere,
and when that fails, they run on the CPU as before. A beta tester on an S25+
found the app heating the phone and draining its battery. In October the GPU
had been tried and dropped: on the S25 Ultra, Vulkan's shaders didn't
compile, and OpenCL lost to the CPU and made the screen stutter. The NPU
doesn't draw the screen: in every run here the GPU stayed at 0%.

**Tried on the S25 Ultra** (4.11.2026), with the app's own model files
through llama.cpp's and whisper.cpp's Hexagon backends:

| | CPU | NPU |
|---|---|---|
| Gemma reading a prompt | 53–64 tok/s | 750–910 tok/s |
| Gemma writing | 14.7 tok/s | 14–16 tok/s (8.2 / 13.9 after a long prompt) |
| The 92 yes/no checks of `MessageTasksMacTest` | 195 s, all right | 38 s, all right; P("כן") within 0.035 |
| A 5,632-token summary pass, reading | 183 s | 8 s |
| A picture | 101 s | 24 s, 97% the same words |
| A 4:40 call | 141–152 s | 48–53 s |
| 100 FLEURS Hebrew clips | 1,325 s, 23.1% WER | 190 s, 22.9% WER |
| Battery, screen off, above idle: the checks / a summary | 719 J / 179 J | 276 J / 33 J |
| Hottest, the same run | chip 61.5°C, skin 43.1°C | chip 48°C, skin 37.9°C |

- **From inside an app.** A test app (another package) opened the NPU
  through JNI as this one does. It needs `uses-native-library libcdsprpc.so`
  in the manifest, extracted native libraries, and `ADSP_LIBRARY_PATH` set to
  their folder before the backend starts. A Galaxy A36 is known to refuse
  apps; then `Npu` keeps the CPU.
- **0.9.38's own engines, inside an app.** The same test app was run with
  0.9.38's libraries and its `LlamaLib` and `WhisperLib`:
  - Each yes/no check with the context kept took 0.15 s, against 0.7–1.5 s
    on the CPU, with the same P("כן").
  - The summary call took 21.5 s.
  - The picture took 20.6 s, read right.
  - Whisper on the call's first 2 minutes took 36.6 s on the NPU and 53.3 s
    on the CPU, with the same words. With so few 30 s windows, setting up
    the NPU weighs more: a whole call gained 3x from the command line.
  - The NPU's memory (5 GB with the vision part) was released when the
    model was freed.
- **Balanced, not full power.** llama.cpp b11800's `balanced` mode read as
  fast as `burst` (838 against 831 tok/s) and wrote 17% slower; `power_saver`
  read 577 and wrote 8.9. b11429 had only full power, so llama.cpp moved to
  b11800.
- **Phones under 9 GB:** as many layers on the NPU as would be copied
  (`Device.layersToCopy`). 28 of 42 read 2.4x faster than none, with the same
  answers. Not tried on an 8 GB Snapdragon: the S24 here is an Exynos.
- **Whisper needed more.** v1.9.5's NPU backend gave wrong encoder output.
  whisper.cpp at 4da27c4 works with `patches/whisper-npu.patch`:
  - The caches are in host memory, because the NPU can't write them.
  - The decoder stays on the CPU. One token at a time is faster there, and
    on the NPU it went wrong.
  - Its NPU-side libraries are named `libwhisper-htp-*`, apart from
    llama.cpp's, since each has its own ggml version.

  About 6% of the words differ from the CPU's, not for the worse. Against
  the full-precision model with beam 5 on one call, the NPU was 8.2% off and
  the CPU 9.7%. On 100 FLEURS clips, the NPU got 22.9% and the CPU 23.1%.
- **Which chips** (`Npu.CHIPS`): SM8650, SM8750, SM8850. The 8 Gen 2 waits
  for an open llama.cpp issue (garbage output on v73), and the 8 Gen 1 isn't
  supported by the backend.
- **If it fails.** A load on it that gives nothing goes back to the CPU at
  once. A native abort can't be caught, so a mark is left before each step
  on the NPU, a load or (0.9.40) a computation. If the app died during one
  twice in a row, the NPU isn't used in this version. If it died computing,
  the job it was doing is done again on the CPU (`Npu.computing`,
  `Npu.forLoad`). The NPU does fail now and then: on 5.11.2026 an S25
  Ultra's summary of a call stopped with "dspqueue_read failed" (the NPU's
  side of the work hit an exception, and llama.cpp's backend aborts on
  that), and the same summary went through a minute later; the same steps
  on the phone (a whole call, then its summary) didn't fail again in three
  tries. The backend aborts on a failed exchange in a dozen places, so
  letting the app go on instead is a patch to it, not yet made.
- **The setting:** Settings → "מתקדם", closed until opened (asked for,
  4.11.2026). "מעבד הבינה המלאכותית (NPU)" is on by default. Its line says
  whether it's used here, and why not. Turning it off and on tries again.
- **Building it.** Qualcomm's Hexagon SDK runs only on Linux, so
  `../android/npu/build-kit.sh` builds what needs it in Docker, into
  `~/.cache/npu-kit`. That's the NPU-side libraries, the interface stub its
  IDL compiler makes, and its headers. Gradle builds the rest on the Mac, and
  without the kit a release doesn't build. Nothing of the SDK is in the
  repository. Its terms sit behind a Qualcomm login and are yet to be read;
  llama.cpp ships the same compiled files in its public releases.
- **Licenses.** For Gemma and Whisper no Qualcomm runtime ships: the
  NPU-side code is llama.cpp's and whisper.cpp's (MIT), and `libcdsprpc.so`
  is the phone's. The models and their licenses are the same. The speakers
  (0.9.41, below) use Qualcomm's QNN runtime, under its AI Stack License.

## What's fixed, and why

| Was a setting in Call Transcripts | Here |
|---|---|
| Speech model choice, download, import | The built-in ivrit.ai Hebrew model only |
| Summary and pictures models | Downloaded automatically on first start |
| Language, speakers, decoding, CPU threads | Hebrew, 2, greedy, automatic |
| Summaries on/off, WhatsApp automatic summaries | Always on |
| Keep the model loaded (5 min, with a notification) | 30 s, enough for the next job in line; no notification |
| Transcribe all calls | Only the people followed |
| Transcribe during calls | Always, except with Battery Saver on |
| Name speakers in earlier calls | Automatic, after recording your voice |
| Hide a group's WhatsApp notifications | Kept, as a switch on a group's page |

## Who said what

A call's speakers are found once it's transcribed (sherpa-onnx, two
speakers, `diarize_jni.cpp`), and each line takes the speaker it overlaps
most. Until 22.10.2026 the speech was looked at in steps of a quarter of a
window (`window_shift_ratio` 0.25, 2.4 times faster than sherpa's 0.1): on a
call of short turns the other side came out as two brief overlaps, and the
S25's 42-second call as one speaker. Now 0.1, as in the desktop app: the
turns alternate as they were said (7.7 seconds for those 42 on the
emulator, 3.1 before). A call transcribed before can be done again: its
menu → "לתמלל מחדש" (all of it, speakers too, summarized again).

## Agents with tools, a beta (0.9.45)

Settings → מתקדם → "סוכנים עם כלים (בטא)": כבוי (the default), למדוד, פעיל.
A chat's summary, a request said at home, a search question and a help
question go to agents that call tools (Gemma 4's own tool calls) instead
of answering in lines the app reads back: the Planner proposes each event,
reminder and change with a call, the Assistant proposes a task, searches
(again in other words if nothing came back) or looks in help. What they
propose goes through the same checks as today's before anything is
saved. למדוד runs them beside today's way, which still saves, and writes
both to the trail ("agents (…), measured: today 41s, …; the agent 37s …",
then the items each found). פעיל uses them, and today's way when they
fail. Only Hebrew chats short enough for one pass go to the Planner.

On a labelled set on the Mac (`AgentsMacTest`: 14 chats × 3 runs, the 15
requests said at home, 6 search and 4 help questions), 6.11.2026:

| | Today | Agents |
|---|---|---|
| Chats: expected items found | 39/39 | 38/39 |
| Chats: items beyond those | 30 | 9 |
| Chats: seconds a chat (Mac) | 4.3 | 5.5 |
| Requests said at home | 15/15 | 14/15 (the miss: "תתקשר" for "להתקשר") |
| Search | 6/6 | 4/6 (two ran out of room before calling; today's then) |
| Help | 4/4 | 4/4, slower |

## Two people, not one (0.9.44)

Asked for two speakers, sherpa-onnx sometimes gave a whole call to one: a
3:24 call with תומר עקירב came out 146 s to one speaker and 2 s to the
other, and so did a 1:20 call (5.11.2026). It groups 10-second stretches,
and the stretches where both talk at once are unlike either voice, so
with two groups wanted the two voices are joined first. Now it splits
finely, and the groups are joined by their own voiceprints (one each,
from up to 30 s of their longer turns), the closest first, down to two,
and to one only if they're alike. Groups too short for a voiceprint
(both at once, noise) are left out. On 16 calls on the Mac: the 14 that
were right stay the same (97–100% of the time), and those two come out
83/60 s and 26/38 s. A few seconds more on the CPU for each call.

Since 0.9.46 the groups' voiceprints are made on the NPU too, where the
speakers' are, all of a call's at once with the model loaded once: each
group's speech in equal pieces of at most the NPU model's 10 seconds,
their voiceprints averaged. On the same 16 calls on the Mac: the same
speakers as one voiceprint each, 100% of every call. On the CPU those
extra seconds were about 7% of the speakers step on the Mac (0.7–6 s a
call), more on the phone, where the rest is on the NPU.

## The speakers on the NPU (0.9.41)

Who said what was the slowest step left: about 100 seconds for a 4:40
call, all of it on the CPU. Most of it is voiceprints: sherpa makes one
for each speaker in every 10-second window, a second apart, ~200 ms each.
On a Snapdragon 8 Gen 3, 8 Elite or 8 Elite Gen 5 they're now made on the
NPU, 7 ms each, the same voiceprints (cosine 0.9998). Three recent calls
on the S25 Ultra (5.11.2026):

| Call | The same speaker as before | Speakers step |
|---|---|---|
| 1:20 | 100% of the time | 20.9 s → 6.4 s |
| 5:32 | 99.4% | 106.9 s → 24.1 s |
| 1:16 | 100% | 21.8 s → 6.5 s |

The rest of the step, finding where each voice speaks, is still on the CPU.

- **How.** Through Qualcomm's QNN runtime, with the model prepared ahead of
  time for each chip on the Mac (Qualcomm's desktop tools, in Docker:
  `../android/npu/build-speakers.sh`). Prepared on the phone instead, it
  would need Qualcomm's 84 MB compiler, and a phone can only prepare for
  its own chip. sherpa-onnx is patched to hand each voiceprint's features
  over (`patches/sherpa-embedding-hook.patch`); everything else in it is
  as it was. The model takes 10 seconds only, so shorter speech is
  repeated to fill them: its voiceprint stays within 1–2% from 1.5 seconds
  of speech, and one voice's voiceprints differ from each other far more.
- **Only to the phones that can use it.** Asked for, 5.11.2026: "like ivrit"
  — downloaded per chip. Not from our own storage: Google Play allows native
  code only from Play, and Qualcomm's license only inside the app. So each
  chip has a Play module (`speakers/`), installed with the app on phones
  with that chip only: 18.8 MB more for them, nothing for others. Others'
  download is in fact 0.5 MB smaller, since the patched sherpa library is
  smaller than the original.
- **If it fails**, as with Gemma and Whisper: the CPU from then on in this
  version, or the call done again on the CPU if the app died during it.
  Without the module (an APK not from Play, another chip), the CPU.
- **License.** Qualcomm's AI Stack License: free, its files only inside the
  app, not on their own; it can be ended without cause. It calls biometric
  identification high-risk and advises against it. Voiceprints here only
  tell a call's two sides apart and find the phone's owner, on the phone;
  nothing leaves it. The runtime's notices ship with it
  (`assets/speakers/QNN_NOTICE.txt`).

## Tabs open at once

Each tab read every chat and call transcript anew whenever it was opened
(the contacts tab every chat four times): seconds, with months of messages
(22.10.2026). Files read are kept parsed while they're unchanged
(`ParsedFiles`: by their time and length, softly, so memory can take them
back), and a tab opened again shows what it showed last while it's read
anew (`loaded(…, cache)`); "למחוק את כל המידע" clears that.

## Health checks

`Health.kt` checks:
- notifications
- call recordings
- call-start detection
- WhatsApp notification access
- All files access
- battery
- exact alarms
- the Phone app's auto-record

Samsung's Phone app keeps its auto-record switch in Android's settings
(`record_calls_automatically_on_off`), where the app can read it
(`Health.autoRecord`; tried on the emulator, Android 15). When it's off:
- setup's step stays open until it's on (checked on coming back);
- בקרוב has the line "הקלטת השיחות כבויה — אין שיחות לסכם · לתקן";
- a call that starts says "השיחה לא מוקלטת", while it can still be recorded
  (`CallReceiver`), at most once a day; and no recording is waited for
  during it.

Where the switch can't be read, the app infers it while it follows a call
(so on Samsung phones only: see "Other phones"). A call that lasts over 90
seconds and leaves no recording means auto-record is probably off. The app then shows "השיחה האחרונה לא הוקלטה", at most once a
day, and the flag clears when a recording turns up or the user taps
"הפעלתי".

Two problems are told by notification even with the app closed, at most once
a day:
- WhatsApp notification access was turned off (`MessageListener.onListenerDisconnected`).
- WhatsApp unlinked the app, if it was linked (`WhatsAppLink`).
- A voice message or picture came in without All files access.

The app is in Hebrew even on a phone set to another language. Its locale is
he-IL (`MainActivity.attachBaseContext`), so Android's own date and time
pickers are in Hebrew too, with the week starting on Sunday.

## Other phones

Calls were read from Samsung's recorder only. Now (`Recorders.kt`,
`Recordings.kt`, `PhoneCalls.kt`, ROADMAP §9):

- **Which Phone app records** (`Recorders.kind`):
  - Samsung's: as before, transcribed as the call goes. Every call starts
    a session, as who it's with shows only once its recording appears;
    a recording of no one followed ends it within seconds
    (`LiveSession.OTHERS_MS`), so nothing waits for that call to end.
    Only the phone's own calls: a WhatsApp call (or another app's) also
    puts the phone off hook, but isn't recorded, so `CallReceiver` leaves
    it alone (Telecom's `isInManagedCall`: apps' calls are self-managed).
  - Another maker's own (Xiaomi, OPPO, OnePlus, Realme, Huawei, Honor,
    vivo, Asus…, mostly on models sold in China and India): read from its
    folder once the call is over. Setup gives that maker's own steps to
    auto-record (`Recorders.howTo`: Xiaomi's, OPPO/Realme/OnePlus's,
    Huawei/Honor's, vivo's; for others, the usual place), then searching
    the phone's settings for "הקלטה", as menus differ between versions.
  - Google's (Pixels, and most other phones sold here): it keeps its
    recordings where no other app can read them. A recording is shared
    into the app by hand: in the Phone app, the call ← ▶ ← Share ←
    IFocus.
- **Folders:** any folder with "call" and "rec" in its path, plus
  Samsung's old `Call/` and OnePlus's `PhoneRecord`. That covers Samsung's
  `Recordings/Call/`, OPPO's `Music/Recordings/Call Recordings/`, Huawei's
  `Sounds/CallRecord/`, Xiaomi's `MIUI/sound_recorder/call_rec/`, vivo's
  `Record/Call/` and Asus's `Recordings/callrecordings/`, but not the voice
  recorder's own folder.
- **Who and when, from the file name** (`CallName`): the time at the end
  (Samsung's `_yyMMdd_HHmmss`, 14 digits, with separators, or OPPO's
  `-yyMMddHHmm`), then the name and/or number before it (Huawei's
  `name@number`, `name(number)`, "Call@" in front). A number alone is never
  taken for a time: it would be from 200X.
- **A name that doesn't say** ("Call recording 3", Asus since Android 13):
  the call it was. The app keeps when each call rang, was answered and
  ended (phone state), and who it was with, from the Phone app's own call
  notification (notification access), but only when that's someone
  followed. A recording that turns up within 10 minutes of a call's end,
  about as long as it was talked, is that call's. Kept 30 days.
- **Shared by hand** (`SharedCalls`, `SharedCallSheet`): "לסכם את השיחה",
  with who and when filled in from the latest call as long as it, or from
  the file's name; who can be changed. It's kept in the app's own files,
  named the way Samsung's are, and summarized like any other call.
- **"The call wasn't recorded"** on another maker's phone: there's no
  switch to read, so 20 seconds after a call of over 90 seconds with someone
  followed, no new recording means auto-record is off (or only for some
  numbers): "השיחה האחרונה לא הוקלטה", at most once a day, as on Samsung's
  without a readable switch. Only where recordings did come or the user
  said it's on: a phone that can't record calls would be told after every
  call.
- **Not on these phones:** transcribing during the call (other recorders
  write formats that can't be read half-written), and warning as a call
  starts (no switch to read).
- **Tried on the emulator** (Google's Phone app), with a call placed from
  the emulator's console and files named the way each maker's are. A
  maker's own Phone app can't be tried there: Android's emulator only
  runs Google's software, so those formats come from what's published
  (ROADMAP §9).

## Sharing with groups (Settings → "שיתוף")

Asked for (19.10.2026): tasks, events and lists shared between people — a
partner, the family — kept in step both ways, with no server of ours.
- **Up to four groups** (`Sharing.MAX_GROUPS`), each a sheet in the owner's
  Google Drive, made by the app (`SharedSheets.create`: tabs "items",
  "members", and "מה זה" saying what it is). Everyone's permission is
  Drive's per-file one (`drive.file`, not sensitive): the owner's covers the
  sheet the app created; a member picks the group's sheet on Google's picker
  when joining (`GoogleAccess.pick`, `rememberGoogleAuth(pickFile)`), which
  is what lets their app at it.
- **What's shared:** what the user picks — "לשתף עם…" on a task or an
  event's sheet, the shopping list's share button, a list's menu, or by
  voice ("…ושתף עם הבית", `Sharing.said`) — and what the user accepts of
  what a group's rule suggests (below). What others share comes in as the group's tasks (the
  chat "<name> · משותף", not listed among the people; its rows say who
  added them), into the shopping list, or into a list of the same name.
- **Syncing** (`Sharing.sync`): after a change to a task, a list or the
  shopping list (a few seconds later), when the app is opened, and every 15
  minutes with a network (`SharingJob`). Three-way (`Sharing.plan`): each
  row against how it was at the last sync; the side that changed wins; both,
  the sheet's, but done stays done; deleted anywhere, or no longer shared,
  deleted everywhere. Without push from a server, a change takes up to a
  quarter of an hour to show on the other phone, unless it's opened.
- **The rule only suggests** (20.10.2026: "מה משותף מעצמו", in the user's
  words). New tasks and events from summaries (`Sharing.assign`), and what's
  already saved when a rule is set or changed (`Sharing.checkRules`, once per
  rule, finished on the next start if cut short), are put to the summary
  model, one group at a time, yes or no for each (`Sharing.rulePrompt`, at
  temperature 0). What it takes is offered — "לשתף עם ״הבית״" on the
  summary's notification (`SharingReceiver`), a line on בקרוב and on the
  group's page, opening a ticked list (`SuggestionsSheet`) — and shared only
  on a yes; what's unticked isn't offered again (`declined:<id>`). Why: the
  first prompt (the groups' numbers per item) shared every item with one
  group, whatever the rule; yes or no, in shuffled batches of ten, still got
  about 1 in 8 wrong each way (gemma 4 E4B, 19–20.10.2026).
- **Inviting is by Google address** (20.10.2026). "להזמין" lists the people
  followed, each with their address (`ContactProfile.email`: picked from
  the contact card with Android's email picker — with no contacts
  permission, a picked card shows the app nothing but its name — or typed,
  in their settings or right there, where a missing one is required), and
  another address. The sheet is shared with exactly those accounts (no
  email from Google); then a QR code and a link (`Sharing.inviteLink`:
  `tpinchasi.github.io/join/#g=…&n=…&f=…`), which only tell the other app
  which sheet. The other phone scans it ("להצטרף בסריקה", Google Play
  services' scanner, no camera permission), opens the link (an app link:
  the site's `.well-known/assetlinks.json`), or sees it in a message from
  someone followed ("…הזמין/ה אותך · להצטרף" on בקרוב). Joining with an
  account that wasn't invited says which account, to send the inviter.
  Until then (0.9.9) "להזמין" opened the sheet to anyone with the link for
  two days; the owner's sync now closes any link access still open.
- **Leaving** deletes what came from the group here; the owner's "למחוק את
  הקבוצה" moves the sheet to Drive's trash.
- **Tried:** the merge, rows, invitations, the rule's answer and "שתף עם"
  by unit tests; the screens on the emulator (no Google account there: the
  join stops at Google's sign-in, and a sync says Google must be approved
  again, with "לאשר את Google"); two phones with two accounts by the user
  (0.9.9, 19.10.2026). The rule's suggestions, the address picked from a
  contact and the invite's screens on the emulator (20.10.2026); inviting by
  address on two phones, not yet.

## Events and tasks, notified differently

Asked for (19.10.2026): they serve different ends. An event comes with a
time (and often a place), so it's notified without asking; a task is
asked about.
- **An event** rings that morning at 9:00 (the evening before at 20:00, if
  it's before 11:00), as before, and, with a time, a heads-up before it:
  an hour by default (Settings → התראות → "התראה לפני אירוע": none, 15
  minutes to 2 hours). Its own sheet: "התראה מוקדמת" for this one, and
  "בלי תזכורות לאירוע הזה" (`ChatTask.quiet`), which rings neither.
- **A task whose time was said** ("להתקשר לרופא מחר ב-10", `ChatTask.timed`,
  kept from the summary's line): it rings then, and 15 minutes before
  (Settings → "התראה לפני משימה עם שעה"; per task, "התראה מוקדמת",
  `ChatTask.lead`). A time the user picks only as when to be reminded
  ("בעוד שעה", "מחר ב-9:00") rings then, with nothing before.
- **A task without a time** doesn't ring. The notification that tells of
  new ones has "להזכיר לי" (one: its sheet, asking "מתי להזכיר?"; more: the
  list), and its sheet has "להוסיף תזכורת"; one with a reminder has
  "להסיר את התזכורת".
- **Voice** (`ui/VoiceReminder.kt`): "מה ליצור?" — "משימה" or "אירוע". A day
  and a time said: saved at once, a task rung then (and before), or the
  event. A task without one: "להזכיר לך?", "בלי תזכורת" by default; an
  event without one: "מתי?".
- `Reminders.aheadOf` decides the heads-up; each task has two alarms
  (`reminder://id` and `reminder://id/ahead`), and the reminder itself
  replaces the heads-up's notification.
- **Tried on the emulator:** an event at 19:30 had alarms at 9:00 and
  18:30, both gone with "בלי תזכורות לאירוע הזה"; "להזכיר לי" opened "מתי
  להזכיר?", and "מחר ב-9:00" rang then only; a task at 16:32 rang "בעוד 10
  דק׳: …" at 16:22 (the setting at 10).

Only a task or an event created is notified, and a task or an event when
it's due (21.10.2026: the summaries' notifications were "annoying, and of
no value"; 22.10.2026: "only notifications about created events, and about
events and tasks scheduled to now" — no more alerts, nor a change or a
sheet by itself):
- **New tasks and events,** themselves, from a chat or a call: "אירוע חדש:
  פיקניק משפחות · יום שישי 11:00", or "2 משימות חדשות" with a line each,
  then where from ("רונית · וואטסאפ"), and with them what was cancelled,
  moved or added to a list, and a sheet to sign up in (never by themselves). Not the summary's first sentence,
  as until then ("סיכום וואטסאפ · …"); the summary is on the person's page.
  The channel is "משימות ואירועים חדשים", and Settings → התראות → "להודיע
  על משימות ואירועים חדשים" turns it off.
- **Working in the background,** Android requires a notification (a
  foreground service): one line, "פועל ברקע", the same throughout, without
  who, what or a progress bar (`workingNotification`; what's being done is
  in "מה קורה עכשיו", a tap away). Its channel is the least important
  ("background"; Android shows it as silent), and it's deferred, so work
  done within 10 seconds never shows it. Tried on the emulator: a chat's
  summary showed "IFocus · פועל ברקע" among the silent ones, then "2 משימות
  חדשות" with both tasks.
- **Unchanged:** the reminders themselves, and what the app can't work
  without (a permission missing, a summary Android didn't let start, a
  sharing group closed).

## Help ("עזרה")

Asked for (19.10.2026): questions on how to do things, answered and
guided, and every setting and every option of a person explained.
- **Where:** the "?" beside the gear on בקרוב, Settings → עזרה → "שאלות
  ותשובות", and the first tour's last step.
- **"איך…?"** (`Help.search`): the question's words (without Hebrew's
  prefixes and small words) matched to 47 topics, by section (`Help.TOPICS`):
  first steps, calls, messages, notifications, a person's settings, lists,
  Google, privacy. It works with no model. Once the summary model is in,
  it also writes an answer from the matched topics only (`Help.answer`,
  in the app's gender-neutral Hebrew), about 9 seconds on the emulator.
- **"קח אותי לשם"** (`ui/Guide.kt`): the topic's screen opens, what it's
  about is scrolled up and lit, with the answer on a card. Places are
  marked with `Modifier.spot("settings:sms")` and the like.
- **Tours:** the first one (Tour.kt), and two more over the real screens:
  Settings (each section) and a person's settings (each option, on the
  first person followed; a group's own options on a group). A person's
  settings are also a screen of their own (`PersonSettingsScreen`), since
  nothing can be lit over a sheet.

## Only the start of a call (Settings → "שיחות")

Asked for (19.10.2026): long calls are mostly talk after the point, and
transcribing them works the phone for minutes.
- **"כמה מכל שיחה לתמלל":** 2, 5 (the default), 10, 15 or 30 minutes from
  the start, or the whole call (`Settings.callMinutes`).
- **After the call** (`Pipeline.run`): the audio is cut at a pause in the
  last 5 seconds before the limit (`Pipeline.cutPoint`), so whisper, the
  speakers and the length are all of the start. **During it**
  (`LiveSession`): nothing past the limit is transcribed, or even decoded.
- **The transcript** keeps the whole call's length (`wholeDuration`, JSON
  `whole_duration`). The summary is told "כאן רק X הדקות הראשונות שלה;
  השיחה נמשכה אחרי זה", so it doesn't take the cut for the end.
- **The rest, asked for** (`CutCalls`):
  - On the call's page, "תמללנו וסיכמנו רק את 5 הדקות הראשונות של השיחה,
    מתוך 42 דק׳" with "לתמלל את כל השיחה".
  - On בקרוב, "N שיחות תומללו רק בחלקן · לבחור": those cut in the last 48
    hours, to pick from ("לא צריך" sets them aside).
  - The dialog says about how long it takes (by how fast the start went),
    and nothing of heat or battery (0.9.40: it worried people).
  - Only the rest is transcribed: what's there stays, the speakers are
    found again over the whole call, and the call is summarized again (its
    open reminders replaced, as "לסכם מחדש").
- **Tried on the emulator** (a 2:35 call, the limit at 2 minutes): cut at
  1:59.5, summarized without the dentist asked for at 2:20; the rest, from
  the call's page, brought it in; the dialog's long version (the length
  set to 42 minutes); "בזמן טעינה" ran 25 seconds after the charger was
  connected.

## A call read only in part as it went

On 21.10.2026 a 42-second call on the S25 came out as its first 8 seconds,
and a task said after them was lost: the recording was read once, 8
seconds in, and no later look found more (the recorder may hold back what
it writes, or rewrite the file at hang-up; the Play build's own log
doesn't reach the phone's, so which wasn't seen). After hang-up, the
finished recording's length is now compared with what was read: more than
2 seconds short, the finished file, which has its index by then, is
decoded the usual way (`LiveSession.Track.decodeFinished`), and what was
transcribed stays. The same 42 seconds, transcribed on the Mac with the
phone's model, came out whole. Tried on the emulator with a recording laid
out as Samsung's, with bytes after 8 seconds the reader can't read (and
the index skips): "00:07 read during the call, decoding the finished
recording", and the transcript was all 30 seconds.

A call transcribed only in part before that (or for any other reason: a
transcript more than 2 seconds shorter than its recording) is offered like
one cut at the limit (`CutCalls.withLength`): on its page, "תמללנו וסיכמנו
רק את 8 השניות הראשונות של השיחה, מתוך 42 שניות" with "לתמלל את כל השיחה",
and on אירועים among "שיחות שתומללו רק בחלקן" for 48 hours. The rest is
transcribed from where it ended, and the call summarized again. Tried on the
emulator: a 15-second call's transcript cut to its first 5.4 seconds.

On 22.10.2026 a 13-second call was still finished short, and offered whole
later: the finished recording's length came from the phone's media store,
which right after hang-up still said 0 (or the half-written file's), so
nothing seemed missing. It's now read from the recording's own index
(`LiveSession.finishedDurationMs`), which Samsung writes at hang-up,
waited for up to 10 seconds.

On 24.10.2026 a 16-second call on the S25 still came out as its first 4
seconds (on 0.9.18, which had both fixes above), and why couldn't be told:
the phone keeps none of the app's own log. Two things since (0.9.23):
- **It's repaired by itself.** A transcript more than 2 seconds shorter than
  its call, and not cut at the limit on purpose (`CutCalls.needsRepair`),
  is a failure, not a choice: its rest is transcribed up to the limit and
  the call summarized again, without asking (`CutCalls.repair`, the queue's
  `repair` runs). Right after a live call (its length read from the
  recording's own index, waited for up to 15 seconds; the short one isn't
  summarized first), and on every opening of the app for the last 48 hours'
  calls (`CutCalls.repairRecent`). Once per call: one that still comes out
  short is offered on אירועים, as a call cut at the limit is; until then it
  isn't.
- **Finished means it stopped growing** (asked for, 24.10.2026: "when
  finished, wait 5 secs to see maybe more is coming"): after the call, each
  recording is finished only once its file has stayed the same size for 5
  seconds (waited for up to a minute); during it, a recording the media
  store lists — Samsung's recorder lists one from its first second — isn't
  finished while it's the only call going on, and with another going on
  only once its file has stayed the same for 5 seconds
  (`LiveSession.settled`).
- **A trail** (`Trail`): what each live call decided — when it began, the
  recording followed, a file that grew with nothing new read from it, the
  media store listing it while the call went on, how long the index took,
  what was read against the finished length, the finished file decoded or
  not, what was transcribed, and the repairs — one file a day in
  Android/data/io.github.tpinchasi.perfectspouse/files/trail/, readable
  over USB (`adb pull`), kept two weeks. Names and lengths only.

## What's being done now ("מה קורה עכשיו")

From the progress notification, בקרוב's work line, and, on every tab, the
sync icon beside the gear while the app is at work, a call going on
included (`ui/WorkScreen.kt`, `Look.WorkButton`; 18.10.2026: the
notification showed work the app had no way to):
- **The job being done:** what and for whom, its stage, how far along, for
  how long, and about how much longer (once a tenth is done). Not why it's
  slow when it's held back (0.9.40: the heat and going slowly worried
  people): a pause between jobs from before says "ממשיכים בעוד רגע", waiting
  for the phone to cool "ממשיכים בעוד כמה דקות". "לעצור" stops it.
- **The queue:** each call and chat waiting, with what's to be done, each
  with an X to take it off. "לעצור הכול" stops everything (also on the
  notification).
- **What's stopped or taken off doesn't come back by itself:** a call is
  remembered (`Jobs.skipped`) so new-recording pickup and the waiting-work
  sweep skip it; a chat's messages up to then are marked (`Chat.skippedTo`)
  so they aren't summarized as new. "לסכם" on its page still does it.

Asked for (16.10.2026): long work left people not knowing what the app was
doing, and the only way out was stopping everything.

## The designer's second review (24.10.2026)

Seventy notes on 0.9.12–0.9.19's screens, all done (0.9.22); the notes are
in the workspace's "UX review notes round 2.txt". Besides the wording:
- **משימות:** the shopping list is the first of the favourites; the task
  groups the user makes are no longer cards but sections of their own, a
  heading each with what's open in it to tick off there, and closed until
  tapped when there are more than five; "קבוצת משימות חדשה" is a button.
- **Tours behind "?":** "מי ומה" and its question are gone from home; the
  help lists the tours first. The tour's open-tasks step is over the Tasks
  screen, its tab lit.
- **A contact's settings:** "מה להראות לך" and "מה יגיע אליך" are a group's
  only (a contact goes by its kind; one set to "רק מה שביקשתי לדעת" before
  can go back), and so is the mode line on the person's page; the rest is
  under "הגדרות מתקדמות"; the Google address is only typed. A group's
  "להסתיר את ההתראות" shows only where it's on, to turn it off.
- **Saved by voice:** "לערוך" beside "לבטל" opens what was saved
  (`Nav.tellWithEdit`, `Nav.editing`); a task's time is said as
  "תזכורת …".
- **Kept as it was, on purpose:** calendar sync says "אירועים", not
  "אירועים ומשימות" as written, since tasks aren't synced; the family
  field the review both renamed and removed is renamed, with its note gone.

## The designer's third review (27.10.2026)

A hundred and fifty notes on 0.9.23's screens, and four of the designer's
rules for the whole app, all done (0.9.25); the notes are in the
workspace's "UX review notes round 3.txt". Besides the wording:
- **A home page, "בית":** a fourth tab, first. The lines of what's missing
  or offered, then "אירועים קרובים" (today's events) with "לכל האירועים",
  and "משימות קרובות" (today's tasks and late ones) with "לכל המשימות".
  "אירועים" is every event to come, by date; the screen of tasks and
  events together is gone: a notification opens its event on אירועים, or
  its task's sheet on משימות.
- **Confirmations:** a task or an event added or changed is said with
  "שינוי" (its sheet again) and "ביטול" beside it (`Nav.tellItem`); every
  "לבטל" is "ביטול".
- **"התראה" → "תזכורת"** wherever it means a reminder ("מתי להזכיר לך?",
  "ללא תזכורת", "תזכורת: שעה לפני · לשנות"); where it means Android's
  notifications ("גישה להתראות", "קבלת התראות") it stays, as in the
  designer's own new texts.
- **"קבלת התראות על משימות ואירועים חדשים"** off: no notifications from
  the app at all, only the reminders set (`Settings.notifies`, checked by
  every notification but the reminders and Android's own while working).
- **A reminder's notification** says its time ("ב-18:00: …"), not how long
  until it; its snooze is "להזכיר שוב". A cancelled or moved item is told
  of only if it's an event: "לא מתקיים …", "מועד … השתנה".
- **Settings:** the choice dialogs (how much of a call, a reminder before
  an event or a task, the calendar) close only with "אישור"; "2 הדקות
  הראשונות" is gone; the help part, the paragraph on services and the text
  to read aloud for one's voice are gone.
- **Contacts:** WhatsApp groups under a heading of their own, "קבוצות".
  A contact's "הגדרות מתקדמות" is a drawer, closed until tapped (open while
  a guide shows it). A group has no choice of what to show: always "הכול".
- **The calendar takes tasks too:** the user's tasks with a day, at their
  time or as a whole day, beside events (asked for in rounds 2 and 3).
- **The help:** "שאלות נוספות" over the questions, "שאלות בסיסיות" first;
  every question and answer is in a Word file for the designer
  (`HelpTest.writeHelp` writes them out, HELP_OUT=…).
- **Kept as it was, on purpose:** a sharing group's rule still only
  suggests (the user, 27.10.2026): its texts say "נציע לשתף" where the
  review wrote "נשתף"; linking WhatsApp still says, under the button, that
  it's unofficial and WhatsApp may block the account for a while — the
  review's card leaves it out.

## Misheard words (0.9.26–0.9.27)

A task or an event made of words heard wrong is repaired when a word a
letter away makes sense of it, and left out when nothing does
(`Misheard.kt`, `Words.kt`; asked for on 28.10.2026, after a call with the
user's wife made "חיים שלי: להספיק מה שנשאר מהאננה לקניון איילון" of "אתה
יכול לחסוך את מה שנותר מהאננה, בבקשה?", and the voice button saved
"להחליף את השואב הידני הארחוטי"). Gemma can't repair a word itself (it
copies the transcript back, or guesses "אננה" → "איילון"); it can tell a
word that doesn't fit, and which of a few sentences makes sense. So:
- **Suspects:** words a Hebrew word list lacks, or has as much rarer than
  a word a letter away ("אננה" 75 times, "אננס" 462), or known only with a
  prefix taken off and a sound-alike letter from a word ("שולכן"); and a
  word the model says doesn't fit and confirms when asked about it alone.
  A word the model takes for a name, a place or a brand ("הירקון",
  "סלקום", "עומרי") isn't one.
- **Repairs:** the real words a letter away (sound-alike letters first —
  ת/ט/ס, ס/ש/צ/ז, כ/ח/ק, ב/ו/פ, א/ע/ה, ד/ט, מ/נ, ל/ר, ג/ק, י/ו) and the
  model's own spelling of the sentence; each sentence scored by how sure
  the model is it makes sense (the chance it answers "כן",
  `LlamaLib.nativeFirstTokenProbability`), the best kept only if it wins
  — for a word that may be real, only if a second question agrees.
- **Left out:** only if a word that isn't one is left, the model says it's
  wrong, the sentence makes no sense, and it can't be a name ("מטרנה").
- **A call's item** is traced to the sentences it came from; when they
  were misheard, or it mixes sentences, or has words none of them has
  (the summary's own), it's written again from the sentence, repaired,
  with who's to do it — the pineapple became "אני: לחסוך את מה שנותר
  מהאננס". Each one goes in the trail file with why.
- **Where:** a call's items; a chat's when its messages have voice notes,
  pictures or videos (typed text isn't misheard); what the voice button
  heard (repaired only — the user sees it).

The word list is FrequencyWords' Hebrew (Hermit Dave, from OpenSubtitles
2018, CC BY-SA 4.0), downloaded with the models (19MB, pinned to its
commit); words said fewer than 20 times are left out, and the words of the
user's typed messages and the names followed are known too. Tried on the
Mac with the phone's model (`MisheardMacTest`, `misheard-cases.tsv`): of
155 correct sentences none changed; of 23 misheard lightly, 16 were
repaired and the rest left as they were; of 10 garbled, 7 were left out;
of 12 kept aside until the rules were set, 11 came out right.

**Faster on the voice button** (30.10.2026: it had about doubled the
wait). Measured on the S25 Ultra with the app's engine and the voice
button's own questions, two recordings:
- **The questions read only where they differ.** The model keeps its
  context between turns of up to 2048 tokens (`LlamaLib.nativeKeepContext`,
  `SummaryModel`). A turn that starts as the one before reads only the
  rest: the sentence with each candidate word differs in one word. A check
  went from about 1.4s to 0.2s, and the misheard-word pass from about 20s
  to 7–9s. That context holds about 156MB, freed with the model. The
  scores aren't bit-identical: read in other pieces, they moved by up to 3
  of 100 (the decisions need margins of 5 and more). llama-server, which
  the rules were tried with on the Mac, reuses prompts the same way.
- **Three quarters of the cores, the fast ones** (`Device.voiceThreads`):
  for what the user waits for, the voice button's questions and its task,
  rather than the summaries' half. 6 on the S25 Ultra, and on the S24 6
  of its 10 (not measured there).
- **Together:** a recording's wait after it's heard went from about 40s to
  about 21s: about 6s of misheard words and 15s for the task.

## A call's tasks: whose, and when (0.9.27)

The summary gave a task the other side asked of the user to them ("חיים
שלי: …" for her "אתה יכול…?"; on the Mac, 4 of 6 runs of a "תוכל לאסוף את
נועה מחר?" call), and dated every task of a call that day when "היום" was
said about anything (the pineapple, 16:20, was late as it was made).
Worded tighter, the prompt didn't stop either. So `CallTasks.kt`, after
Misheard, from the sentences each task came from:
- **Who:** a task the other side said is asked about on its own: "her, or
  the phone's owner?" (11 of 12 right on the Mac; when it names someone
  else, the summary's stays).
- **When:** kept if one of its sentences says a day or an hour, or it's the
  day of an event of the same call (a cake for Friday's party); otherwise
  none. Each change goes in the trail.

And a task with a day but no hour isn't late until the day is over, and
shows the day alone ("היום", not "היום ב-9:00").

## The messages' tasks too: whose, and when (0.9.28–0.9.29)

Two of the S25's on 28.10.2026: a parent's question to the class's group
("מישהו יודע במקרה … מהיכן הם אמורים להביא את חלקי המדידה???") became
the user's task "לבדוק מה להביא לשיעורי בית", dated that day and late at
once; and "היום יום רביעי" (said on a Wednesday: today) made an ultrasound
that day an event on the Wednesday after. So `MessageTasks.kt`, after the
tasks get their messages (Chats.withSources), as CallTasks does for calls:
- **Who, in a group:** a task made the user's is asked about the message
  it came from — "the phone's owner, whoever wrote it, or everyone?" (8 of
  8 on the Mac; the owner named by name counts as the owner, after the
  writer, whose name may have it: "עינת אמא של תומר").
- **Who, with one person** (0.9.35): a task the summary made the writer's
  is asked about their message — "do they ask the phone's owner to do
  it?", P("כן") at least 0.8. "תכין גחנון היום בארבע", from his wife, had
  been made hers: on her page only. On the Mac (`MessageTasksMacTest`), 36
  of 36: every request at 0.93 or more, what they'll do themselves at 0.68
  or less. Asked to pick "them or the owner" instead, it gave the owner 6
  of theirs. Left as they are: a mixed sentence ("אני אסיע ואתה תאסוף")
  and "תזכיר לי…".
- **To do, or only to answer** (0.9.36): with one person, a task of the
  user's that only their messages are behind (none of the user's own) is
  asked once more — "something to remember and do, not only to answer?" —
  and left out under P("כן") 0.5. A user's chat read from notifications
  (so without the user's replies) made "להבין את הכוונה של השיעור השני"
  of a forwarded question. On the Mac, 56 of 56: requests at 0.93 or more,
  questions and news at 0.28 or less; the who question gave those
  questions yes (up to 0.99), so it's a second question. Run as the phone
  does on that chat (`ChatSummaryMacTest`), 5 of 5 runs leave the user no
  task from the notifications alone, and keep "לבקש קבלה על שם לידור
  יעקב" with both sides. A task left out leaves only its length in the
  trail. The same chat's "11.2026" was the parser's: "03.11.2026" opening
  the line lost "03." as a list's number; now a list's number has no digit
  after it, a date before the colon is the when, and a task without words
  isn't one.
- **When:** kept if one of its messages says a day or an hour, or it's the
  day of an event of these messages or a saved one; otherwise none. A
  call's tasks keep the day of a saved event too.

**A day's name said on that very day** (0.9.29) may mean it or the same day
a week on: "היום יום רביעי" is today, "נתראה ביום רביעי" most likely next
week. Until then, a weekday always became the next one, and the model
copied it: the ultrasound. Now both are given ("יום רביעי [2026-10-28 או
2026-11-04]", `Chats.annotateDates`), and the prompts say to pick the one
that fits what was said; on the Mac the model did, from the whole
conversation, in 3 of 4 cases (12 of 12 runs). Left with both, the item
is settled by how people speak (`Chats.settle`): on the day itself they
say "היום", "הערב", "הבוקר", so that day only if its hour hadn't passed
when it was said and what it came from speaks of the day itself; else the
week after. The voice button does the same.

## A sign-up list with no headings (0.9.30)

A picnic's list in the class's group had no heading row: its first row
was "פיתות חצי | עילם רויזמן". The app took that row for headings, found
no word in it for names ("מי מביא", "שם"…) and no dates, so nothing to
sign up in, and the list was never offered. Now a list is also told by
its shape (`SignUps.shaped`): one column of things filled in almost every
row, and beside it columns filled in some rows and empty in others, their
filled cells like names (a few words, no digits). Its first row is a
heading only if its thing reads as one ("פריט", "מה מביאים"). A phone list
(digits) or a table with nothing empty isn't one. Read again within a day,
the lists already there are offered.

## Everything from everyone (0.9.27)

No "what to show" anywhere: "רק מה שביקשתי לדעת", "רק סיכומים" and "רק
כשיש לי משהו" went for contacts too, as for groups in 0.9.25 (the user,
28.10.2026). A profile saved with one of them reads as "הכול"
(`Profiles.load`); the friend and colleague kinds no longer start with one.

## A conversation summarized as it goes (0.9.39)

A beta tester on 0.9.35 waited long for a chat's summary. The wait was by
design: 5 minutes of quiet with a person, 30 with a group, so a
conversation would be read whole. Now a minute is enough for both
(`ChatSummaryJob`), and so as not to lose what came just before, it's read
with the new messages (`Chats.rolling`, `Chats.earlier`):
- **Going on** (its last summary ended at most 30 minutes before, and had at
  most 40 messages): the earlier part is read again, above a line "===
  הודעות חדשות ===", and the summary is written again whole, replacing that
  one. Events and reminders come only from the new messages, including what
  they ask after the earlier ones.
- **Otherwise** the last 12 messages of the 3 hours before are read as
  context only.
- **What it decided** stays the user's: what the earlier part made isn't
  made again (`Chats.notFromEarlier`: an item only the earlier messages are
  behind is left out), and what the new messages change of it is cancelled
  or moved ("Cancellations and changes", `SavedChanges`). The notification
  speaks only of what the new messages made.

**Tried** on the Mac's Gemma (`RollingMacTest`), four conversations in
parts: a meeting moved by its hour, then "forget the milk, I bought it";
a class trip put off to Sunday, then "בהצלחה לכולם"; an appointment moved
to Monday, then "don't forget it"; a dinner an hour later asked to start
earlier. All end as they should: moved, cancelled, nothing made twice,
nothing from good wishes.

## Fewer tasks and events (0.9.39)

The same tester: "Tasks generated from calls are mostly not real or not
relevant", and "most calls and messages should produce no new task or
event". The summary is asked to miss nothing, so each item is now asked
about once more, on its own, against what it came from (P("כן"), as the
other checks):
- **A call's** (`CallTasks.real`): each of the owner's tasks, about the
  sentences it came from with the ones around them — "does the owner need
  to do it after the call, because they were asked or said they would?"
  (under 0.5: left out); each event — "one the owner must remember because
  they or their family will take part or were invited, not others', not
  one that's been?" (under 0.35).
- **A group's** (`MessageTasks.toDoInGroup`): a task of everyone's, "does
  each member of the group need to do it?"; of the user's, the same, or if
  the message names them, "does it ask the owner to do it?". Asked as one
  question, "can someone give Yoav a lift tomorrow?" and "does anyone know
  a swimming class?" were yes.
- **Events in messages** (`MessageTasks.attended`): "one that hasn't been,
  that the owner or their household (in a group: its members or their
  children) take part in or are invited to — not only told of?" (under
  0.4: left out). Someone's own plans ("my meeting with my boss tomorrow")
  are left out too.

On the Mac (`OverEagerMacTest`), 79 of 79: 32 call items, 31 group tasks,
16 events. The wordings that lost were kept in the test, side by side.

## The beta tester's easy fixes (0.9.39)

- **Delete apart from done, by a swipe** (see "Screens").
- **Deadlines in groups:** a group's task for everyone with a day ("כולם:
  להעביר 30 ש״ח לוועד") is the user's too: on בית, and its alarm rings
  (`Reminders.everyones`). Only until its day is gone (0.9.40): in 0.9.39
  every group's past ones came up on בית at once, late, and looked like
  tasks seen to coming back (the user, 5.11.2026).
- **An event deleted takes what's for it** (0.9.40, `Chats.setTask`): its
  tasks ("להביא תחפושת") were left behind its back, their event gone, and
  showed on their own; one was a carnival of 30.10, a week after.
  "ביטול" brings them back with it.
- **"לבטל" beside each permission** (Settings → "הרשאות", `ui/Revoke.kt`), as
  easy as granting. Where Android lets an app give one back (recordings,
  calls, SMS: Android 13 and on), it asks, closes the app, and Android
  takes it back within about a minute (tried on the emulator, with the
  notification listener bound). Otherwise it opens Android's page at that
  one switch: notifications, notification access, exact alarms, all files.
  The WhatsApp folder is let go at once.

## No word of heat (0.9.40)

The app went on holding back to keep the phone cool, but stopped saying so:
"כדי שהטלפון לא יתחמם", "מחכים שהטלפון יתקרר", "המכשיר עלול להתחמם",
"ולכן לאט יותר" worried people (the user, 5.11.2026). The waits say only
when the work goes on, and the help and the NPU's line speak of speed and
battery.

**The two models apart on the NPU.** Kept loaded after a job, the summary
model on the NPU left an S25 Ultra 0.93GB of 4.8GB free, memory Android
can't take back as it can a file's. With the speech model beside it, in
another app as it happened, Android killed 75 apps in 20 seconds, this one
twice. So before the speech model loads in the background, the summary model
is freed unless 1.5GB would be left (`Pipeline.openWhisper`,
`SummaryModel.onNpu`); the voice button keeps it, its question coming at
once. On the CPU, as before. Keeping the speech model loaded instead would
have saved 10 of 51 seconds on a 4:40 call (its load takes 0.9s; the first
transcription warms the NPU), so it isn't kept.

## The queue kept through a crash (0.9.40)

What's waiting to be transcribed or summarized was only in memory. When the
app died on an S25 Ultra (the NPU, 5.11.2026), a dozen calls brought in from
before went with it; only new calls are picked up again by themselves
(`NewRecordingJob`), and calls transcribed but not summarized when the app
is opened (`Backlog`). Now the queue is written down as it changes, with the
job being done and what each was asked for (`Jobs.save`), and queued again
after the app comes back (`TranscribeService.restore`): when Android binds
the notification listener again (about 3 seconds after a crash on the
emulator), when the app is opened, and when a recording comes in. A call
transcribed but not summarized goes back to be summarized. The job being
done when the app died twice in a row isn't tried a third time: a call says
"לא הצלחנו לסכם את השיחה הזו", a chat's messages wait for "לסכם". Tried on
the emulator: a summary under way, `am crash`, and it ran again and finished.

## Talks apart, and the NPU tried again (0.9.47)

**Talks hours apart.** A chat's lines had a line for each new day and no
times, so within a day Gemma couldn't tell a talk at five from another at
ten, and a long chat (an import, "לסכם מחדש" over a week) was cut into
parts wherever a part was full, in the middle of a talk. Now a break of an
hour or more gets a line with the time the talk went on ("--- 19:21 ---",
`Chats.summaryInput`'s `breaks`), and a part ends at the last new day, or
else the last break, in its last 40% (`Summarizer.splitAtBreaks`). Tried on
a real week of a one-to-one WhatsApp chat (381 messages, nine topics that
interleave over the days), five runs each on the Mac's Gemma, scored
against the week's items as read by hand (`TopicsMacTest`):

| | right items | right but whose wrong | not items |
|---|---|---|---|
| as before | 2.6 | 1.8 | 3.2 |
| with break lines | 3.4 | 1.4 | 1.6 |
| with break lines, cut at them | 2.8 | 0.6 | 2.0 |

The break lines are 1.8% more of the input (126 tokens in that week); the
summaries took as long (39 s before, 39–42 s after, on the Mac).

**The NPU tried again.** Of nine times the app stopped during a step on the
NPU on an S25 Ultra (5–7.11.2026), Android's own records say four were
crashes — three of them ggml's Hexagon backend throwing "fastrpc_mmap
failed", once for Whisper while the voice button was in use, on screen, and
the app wasn't opened again by itself — and five were Android stopping it
for memory a few seconds after Gemma loaded on the NPU, which the app had
blamed on the NPU. Now the error is caught, the model loaded afresh and the
step tried again on the NPU up to twice, then on the CPU for that job only
(ARCHITECTURE.md §2); a stop for memory isn't counted; and the trail says
each time ("a step failed on it… again on the NPU, try 2", "the step went
through on the NPU, try 2") and how much memory was free when Gemma loaded.

## Stopping to follow a sender hung the app (0.9.48)

On an S25 Ultra (8.11.2026, 0.9.47) "להפסיק לנטר" for an email sender
froze the screen until Android offered to close the app. Android's report
showed two threads each waiting for the other: the screen's, deleting the
sender's chat (`Chats.delete`, holding Chats' lock) and on to
`Reminders.sync` → `Sharing.later` → `Sharing.groups`, waiting for
Sharing's lock; and a sharing group's sync in the background, holding that
lock through its calls to Google and waiting for Chats' to read the chats.
A sync now has a lock of its own (`Sharing.sync`), `Sharing.forget`
deletes the group's chat after letting go of Sharing's lock, and deleting a
person or a sender runs off the screen's thread (`PersonScreen`,
`BlockSender`). The bug was there before 0.9.47; a sync running at that
moment is what made it happen.

## Fixing a task, and fewer wrong ones (0.9.49)

Asked for on 10.11.2026: a task's words were sometimes wrong, with no way
to fix them, and many tasks were irrelevant or plainly wrong.

- **"עריכה"** in a task's or an event's sheet (or a tap on its words):
  its words and, a task's, whose it is. The model's words are kept
  (`ChatTask.original`); summarized again, an edited one isn't replaced,
  and its old words don't make it again (`Chats.merge`, `Dedup`).
- **The misheard-word repair made some of them** (the S25's trail,
  1–10.11): it rewrote an item from a sentence that only shared a word
  with it ("לבדוק את הבעיות בתוכנה" became «תומר עקירב: לבדוק את בעל
  הטלפון», a "טוב, בסדר." «אני: להמשיך בשיחה»), and its prompt's name for
  the user leaked into one («בעל הטלפון: להכין פיצה טעימה»). It now
  rewrites only from the sentence its doubtful word was heard in, and never
  keeps a rewrite with that name in it (`Misheard.item`).
- **One last check on each of the user's tasks, from any source**
  (`RealTask`): the checks before it asked only some (the other person's
  requests, a group's, a call's), never what the user's own words were
  behind. Three general questions, P("כן") each: is its action said in
  words that mean something; is it something to do after the talk, asked
  or promised, not done already, not a rule to keep, not an offer; is it
  for a time or a thing, not a way to behave from now on. Unclear or not
  to do: left out. Not sure, or a rule: **"לבדיקה"**, at the top of
  משימות, with "להשאיר" and "לא משימה" — kept apart in the chat
  (`Chat.review`): no reminder, notification, calendar or sharing until
  kept. On the Mac (`RealTaskMacTest`): of 12 wrong ones like the S25's,
  none kept (4 left out, 8 to review); of 19 real ones, all kept; of 20
  held out, 19 kept and one to review. The thresholds were set on the
  first 31.
- **"זו לא משימה"** in a task's sheet, and "לא משימה" in "לבדיקה": gone,
  and its words aren't made into a task in that chat again
  (`Chat.dismissed`).

## Only alerts on topics, per person (0.9.50)

Asked for on 10.11.2026: some people's messages should make no tasks or
events, only an alert, one that jumps out, when they talk about something
the user cares about. Per person (the user's word), and easy to set up.

- **Chosen in their settings:** "מה לעשות עם ההודעות של X?": "משימות
  ואירועים" (as everyone) or "רק התראות על נושאים"
  (`ContactProfile.topicsOnly`, `topics`). Then "על מה להתריע לך?": the
  topics their last two weeks of messages are about, looked for once in the
  background (`TranscribeService.suggestTopics`, `TopicAlerts.suggest`) and
  offered as chips, and the user's own. With no topic chosen nothing
  changes: tasks and events go on (`ContactProfile.alertsOnly`).
- **Said where it shows:** "רק התראות: מניות · SanDisk" under their name in
  אנשי קשר and on their page, and "מה יגיע אליך" in their settings. The
  "what to show" modes that went in 0.9.27 went quiet unseen; this one is
  chosen, shown, and alerts.
- **Each time they go quiet a minute** (as summaries, ChatSummaryJob), the
  new messages are looked through for each topic before the summary, the
  way "רק מה שביקשתי לדעת" did (Watch: the model gives the numbers of the
  messages about it, which are then quoted as written). A call with them is
  looked through the same way. The summary is kept on their page; no tasks
  or events come of them.
- **The alert:** one for the burst, heads-up, on a channel of its own
  ("התראות על נושאים"): "מניות, SanDisk · תומר עקירב" and what they wrote
  about it (not the user's own messages); "לפתוח" and "לא בנושא". "לא
  בנושא" (there, or on their page's "התראות על נושאים" list) keeps those
  messages as examples of what the topic isn't, given with the question
  from then on (`TopicAlerts.markOffTopic`).
- **On the Mac** (`TopicAlertsMacTest`, the user's real chat of 1–7.11,
  "מניות | SanDisk | האלגו", a day at a time): one alert a day at most, on
  the days they talked of them; one message marked "לא בנושא" (a forex
  position under "מניות") took 4.11's 27 lines to 6. Alerting on every
  message, with the user's own, had been 40 alerts on 4.11 alone. Offered
  for that chat: סנדיסק, פאונד, אלגואים, זהב, ריצות…; asked for "topics",
  the model first gave categories ("התנהלות משפחתית"), so it's asked for
  the thing itself, as the messages name it.

## Found capturing 0.9.50's screens (0.9.51)

- A task's sheet scrolls: with "עריכה" and "זו לא משימה", a task with a
  reminder had "מחיקה" and "זו לא משימה" below the screen.
- A topic's alert is at its own message's time (`TopicAlerts.timeOf`), not
  the burst's last; a message about two topics is under both ("SanDisk
  ב-880" was only "מניות"), one row on the page; and a message alerted once
  isn't again when summarized again ("לסכם מחדש").
- The badge's topics are "מניות, SanDisk": "·" already parts it from who
  they are.

## Tasks and topic alerts, each on its own (0.9.52)

The user, 11.11.2026, on 0.9.50's choice of one or the other: "by default
both notifications and events and tasks are enabled; the user can disable
each separately, or enable all." A person's settings now have two
switches, both on: "משימות ואירועים" (`ContactProfile.noTasks` when off)
and "התראות על נושאים" (`noTopicAlerts` when off), which alerts once there
are topics (`alertsOn`). Topics are offered from their messages when asked
("להציע נושאים מההודעות"), not each time the settings open: it's the
model. What's not as for everyone is said under their name ("בלי משימות
ואירועים · התראות: מניות, SanDisk") and in "מה יגיע אליך".

## Found capturing 0.9.52's screens (0.9.53)

- In אנשי קשר, what's not as for everyone is a line of its own under the
  name: beside it, a long one pushed the name out of the row.
- "מה יגיע אליך" with tasks on says the summaries as for anyone ("סיכום של
  כל שיחה והודעות"), not "סיכומים, בדף הזה".

## Three questions, in the user's words (0.9.55)

0.9.54's chips weren't what the user meant (11.11.2026): each question is
the user's own words, set by what the contact is (Kinds), and the general
prompt ("נושאים שחשוב שנשים לב אליהם") is gone.
- "אילו אירועים לשמור?" and "אילו משימות לשמור?": a switch, on, and the
  words (`events`, `tasks`; Kind.events, Kind.tasks, "הכול" for a spouse).
  Each event and task is asked about its kind's words (`Wanted`: P("כן")
  ≥ 0.5 kept, < 0.03 left out, between to "לבדיקה"), with who the messages
  are with and who's to do it. On the Mac (WantedMacTest, 42 cases): 27 of
  28 wanted kept and 1 to review; of 14 unwanted, 11 out, 2 to review, 1
  kept. Thresholds set on that same set.
- "על מה להתריע לך?": off; on, it must be written (saved off when not),
  and TopicAlerts looks for what's written. Suggested topics are added to
  it with a tap.
- Summaries lean on what's written for each kind that's on (`summaryFocus`).
- Saved before: the kind's words; an "על מה להזכיר לך" of the user's own
  becomes the tasks' words. focus and remind are no longer read.

## Found capturing 0.9.55's screens (0.9.56)

- An old "על מה להזכיר לך" isn't carried over into the tasks' words: it
  was of events and tasks alike ("אירועים ותשלומים" as a class group's
  tasks). The kind's words instead.
- "מה יגיע אליך" says the words once, and says what's off ("בלי אירועים").
- The examples under the fields are a group's for a group.
- "לבדיקה" says events when there are some, and each row its day.
- Their page's section is "התראות שביקשת" (the notification channel too).
- The tour has a step for each of the two questions.

## Found capturing 0.9.56's screens (0.9.57)

- The tour's tasks step lights the question's row, as the events step does.
- The events step says "את מה שכתבת", not "אותן".
- A row in "לבדיקה" has its day on a line of its own, apart from when it came.
- That day is coloured as a reminder row's (an event's tertiary), not in the red of lateness (0.9.58).

## Forwarded WhatsApp messages (0.9.59)

The user (11.11.2026): a forwarded message was read as the words of whoever
forwarded it. WhatsApp says a message was forwarded only to a linked device
(ContextInfo.IsForwarded, whatsapp/events.go); its notifications don't.
- `ChatMessage.forwarded`, from the link; a message saved from its
  notification is marked when the link brings it (addHistory).
- What the model reads: `דנה: [העביר/ה הודעה שמישהו אחר כתב:] «…»`, and
  in the header who "I" and "you" are in it. Sources (its "מה יצר") too.
  On the Mac a teacher's notice forwarded by a parent was then the
  teacher's, not "המחנכת דנה".
- The summary still made a manager's forwarded requests the user's, and
  so did MessageTasks and RealTask. So `Forwarded`: a task of the user's
  that only forwarded messages are behind is kept if the one who forwarded
  it asks it of the user in their own words around it (P("כן") ≥ 0.5),
  else it goes to "לבדיקה" — never left out. On the Mac (9 cases) only
  "תוכל לטפל בזה?" came out yes (0.79); the rest at 0.27 or less, the
  user's or not (a notice to parents or tenants doesn't say whose it is).
- The message list says "הועברה".
- Found capturing it (0.9.60): "מה יצר" shows a forwarded source as
  "הועברה על ידי מיכל: «…»", not the model's mark; a "לבדיקה" row says why
  it waits ("מהודעה שהועברה: לא ביקשו ממך במפורש", or not sure it's the
  user's) and, tapped, shows what made it before it's kept.
- 0.9.61: "מה יצר?" in the link colour; what made it shows under where it's
  from, not between.

## Made-up tasks and "we have some" (0.9.62)

On the S25 (12.11.2026), חיים שלי's chat had two things on the shopping
list and a task she never wrote:
- Her 30-line shopping list (21:18) went on the list, and the summary read
  it as one line, "[רשימת קניות: 30 פריטים — כבר ברשימת הקניות]". From it
  the phone's Gemma wrote "להכין צלעות לארוחת הערב" (due that morning at
  9:00) and, most likely, "ירקות בסוקולוב" for the shopping list. Neither
  word is in any of her messages. Misheard looks for words none of the
  messages has only in what was heard or read (voice, pictures); typed
  messages had no such check. So `Grounded`: a task or event none of whose
  words (three letters or more, by stem; not abbreviations) is in what the
  summary read (header, earlier lines, new lines) is left out, before a
  list or the shopping list takes it. It is lenient on purpose: one word
  read keeps it. It is skipped for a chat that isn't mostly Hebrew. On the
  Mac (GroundedMacTest, 5 chats × 3 runs) it left out none of 26 real items.
- "יש פירורית", after "דרך אגב, צריך להכין שניצלים" / "נגמר", went on the
  list (0.94): the question saw the message alone. It now gets the talk
  around it (the half hour before, last 6; the ten minutes after, first 3),
  and each thing taken is asked again: "לפי השיחה, האם כבר יש X בבית, כך
  שלא צריך לקנות?". On the Mac that's 0.92 for it, and at most 0.02 for
  each of the 23 things asked for (ShoppingMacTest). Rewording the first
  question only moved the mistakes elsewhere ("אל תשכח את המפתחות",
  "קולורבי").

- 0.9.63: an event already over when it's saved is left out (`Over`): of a
  day only, a day before today; at an hour, an hour after it. A call of
  5.11 with תומר עקירב, transcribed only on 11.11 as the queue caught up,
  made "פגישה משפחתית עם הילדים" on 5.11 from "רביעי חמישי עם הילדים אחר
  הצהריים, נצא עם הילדים", said by him. CallTasks' event question let it
  through at 0.39 on the Mac (the bar is 0.35): "נצא" may include the user.
  No bar parts it from a real invitation (a wedding's is 0.48), so it's in
  OverEagerMacTest as a known miss; one on a later day would still come in.

## Typos, and whose an event is (0.9.64)

On the S25 (12–13.11.2026):
- "צריך חצאת ברבע ל" from חיים שלי (meaning "לצאת", to leave at a quarter
  to), after "תוכל לקחת את קיקי?", put "חצאת ברבע" on the shopping list
  (0.98; "צריך לצאת ברבע ל" is 0.02), and the summary's "חצאית ברבע" too.
  Misheard's spelling repair ran only on what was heard or read, and the
  word list knows every word of the user's typed chats, her typo too.
  Now a message the shopping question says yes to is checked as Misheard
  checks a transcript, with the message's own words not known for it
  (`Words.without`), and asked again as most likely meant: each word
  repaired, and each that isn't a word (and the model says is wrong) as
  the word that made more sense of it, if one did (`Misheard.Result.likelier`:
  "לצאת" scored 35 against 8, too little to repair the cut-off sentence).
  Both must say yes; the things are still taken from what was written.
  ShoppingMacTest with the word list: requests 18/18 (גבנצ, לואקר, קרמבו,
  פירורית added: names the list lacks stay), others 25/27 (the old two),
  in talk 10/10 (the typo and "צריך לבתוב לה משהו" added).
- A thing the summary took to buy is kept only if the word it is (its
  first, by stem) is in what the summary read (`Shopping.written`): the
  summary spelled her typo as a skirt.
- A parents' group's "טקס בנות מצווה שכבת ו׳" came out "טקס בת המצווה של
  אמליה": the one who wrote it is saved as "מאיה אמא של אמליה". The events
  line asked "מה, של מי ואיפה", and the slot was filled from the sender's
  name. It's now "מה ואיפה", and "כש{in} נאמר של מי האירוע, כתוב את זה
  ב"מה"". Telling it a sender's name isn't whose, or "של מי (רק אם ההודעה
  אומרת)", made it worse (9/15, 8/15: it named the sender more). On the Mac
  (EventOwnerMacTest, 6 chats × 5 runs) 30/30, from 26/30: "מסיבת חנוכה
  לכל הכיתה" from "דנה אמא של יואב" was "של דנה" in 4 of 5; "יום ההולדת
  שלי", "אחותי מתחתנת" and "יום ההולדת של נועה" keep whose they are.

## A line in brackets isn't a task (0.9.65)

- On the S25 (14.11.2026, 0.9.61) חיים שלי's "כשאתה בא תביא לזוזו מברשת
  שניים" made, next to the real task, the task "(אירועים חדשים
  מההודעות)": the model's own aside under the reminders. Not reproduced on
  the Mac (20 runs). The same chat summarized again 4 minutes later wrote it
  again, and RealTask left it out (clear 0.12; 0.05 on the Mac); the first
  time it was kept with nothing in the trail. A check that throws keeps the
  item, and a release build keeps no log.
- Chats.parseTasks: a line wholly in brackets, "(…)" or "[…]", is not an
  item (a task's own brackets, "להתקשר לרופא (בבוקר)", stay).
- RealTask and Wanted: a question that fails keeps the item, as before, but
  says so in the trail ("couldn't ask … — kept").

## Not done yet

The UX review suggested these follow-ups:
- grouping "כדאי לזכור" by kind (likes, gift ideas, what's on their mind,
  dates), letting passing worries fade
- a yearly reminder for a date in a detail (a birthday)
- a morning digest notification
- a home-screen widget

## Code

The full map, file by file along each flow, is in
[ARCHITECTURE.md](ARCHITECTURE.md); a few of the files:

- `Settings.kt`: what the user chooses (people, quiet groups, notification
  preference) and the fixed values.
- `Models.kt`: the downloads.
- `Health.kt`: the checks.
- `Backlog.kt`: work that waited for the models.
- `CatchUp.kt`, `SmsInbox.kt`, `ChatImport.kt`,
  `WhatsAppExport.kt`: bringing in what was said before (above).
- `WhatsAppLink.kt`, `ui/LinkWhatsApp.kt`, and `whatsapp/` (Go): WhatsApp as
  a linked device (above).
- `Documents.kt`, `Links.kt`, `SharedFiles.kt`, `ui/SharedFileSheet.kt`:
  Word, Excel and PowerPoint files, Google links, and sharing into the app
  (above).
- `SignUps.kt`, `GoogleSheets.kt`, `GoogleAccess.kt`, `ui/SignUpSheet.kt`:
  signing up in a shared sheet (above).
- `CalendarSync.kt`, `ui/CalendarPicker.kt`: events in the user's calendar
  (above).
- `People.kt`: the people-centered views over the stores.
- `Reminders.kt`: alarms and notifications.
- `Dates.kt`: Hebrew dates.
- `Summaries.kt`: reads a summary's sections.
- `ui/`: the screens.
  - `Setup.kt`: each permission step, shared by first start and "לאפשר".
  - `Theme.kt`: the warm palette and Rubik.
- **Copied from Call Transcripts and adapted:** the pipeline, live call
  transcription, WhatsApp listener, chats and summarizer. Their README
  explains how they work.

Rubik (`res/font/rubik.ttf`) is under the SIL Open Font License
([RUBIK-OFL.txt](RUBIK-OFL.txt)).
