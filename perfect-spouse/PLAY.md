# Publishing Perfect Spouse (IFocus) on Google Play

The app is called **IFocus** on the phone and in the store from 0.9.3
(18.10.2026; it was EasyLife from 15.10.2026, and "שמתי לב" before);
"Perfect Spouse" is the project's name in this repo. The
package name, `io.github.tpinchasi.perfectspouse`, stays: Play doesn't let it change.

The Play version is the `play` flavor of the app: the same code as the one
`deploy.sh` installs (`full`), less what Play's policies don't allow this app.
Checked against Play's rules on 14.10.2026; they change, so check the Play
Console's policy status before each release.

## What's different in the Play version

| | full (`deploy.sh`) | play |
|---|---|---|
| Earlier SMS, from the inbox (READ_SMS) | yes | no: only the phone's default SMS app may read it |
| WhatsApp's voice messages and pictures | "All files access" | the WhatsApp media folder, picked once (Android's folder picker) |
| Exact reminders | USE_EXACT_ALARM, granted at install | SCHEDULE_EXACT_ALARM, which the user allows (setup asks) |
| Battery | asked in a dialog | Android's battery settings are opened |
| Hebrew speech model | in the APK | downloaded on first start, from [tpinchasi/ivrit-whisper-large-v3-turbo-ggml-q8enc-q5dec](https://huggingface.co/tpinchasi/ivrit-whisper-large-v3-turbo-ggml-q8enc-q5dec) (an install-time asset pack until 22.10.2026) |
| Signed with | the debug key | your upload key (below) |

New SMS are read from the messaging app's notifications in both.

Google Messages reads the inbox because it's the default SMS app. Other apps
may only with one of Play's exceptions, granted after review: anti-phishing,
backup, caller ID and spam, smartwatch companions, syncing across devices,
device automation, enterprise archiving, in-car use, emergency alerts, cell
broadcast, SMS payments, budgeting. Summarizing SMS into reminders isn't one
of them. Device automation is the nearest, and unlikely to pass. Asking
anyway (Permissions Declaration Form) risks holding up the review, for what
the inbox adds: SMS from before someone was added.

**Reading WhatsApp directly (the linked device) is in both, by your choice.**
Play doesn't allow apps that use a service in a way its terms forbid (Device
and Network Abuse policy), and WhatsApp's terms forbid unofficial clients.
There's precedent the other way: Beeper is on Play and connects to WhatsApp
through whatsmeow too. The risks: rejection at review; removal later, if
Meta complains, and a strike on the developer account; and WhatsApp may ban
a linked account.

## Already done in the code

- Targets Android 16 (API 36), as Play asks of new apps since 31.8.2026.
- Native libraries aligned for 16 KB pages: the engine's (llama.cpp, whisper)
  and the WhatsApp link's (Go). Play asks it of apps targeting Android 15+.
- Builds as an App Bundle: a phone downloads about 57 MB (bundletool
  `get-size total`, arm64; Play's cap for the base: 200 MB).
  The speech model, 810 MB, is downloaded by the app on first start with the
  summary models (5.6 GB in all), from the app's own Hugging Face repo
  (`Models.speechModel`, pinned to its revision). Until 22.10.2026 it was an
  install-time asset pack: 810 MB more in every download from Play. An
  install of a version with the pack loses it with the update, and
  downloads it once.
- Shrunk and obfuscated with R8 (`app/proguard-rules.pro`), for Play's
  "DEX code optimisation" check, which asks for at least 25% in each
  category: about 96% of classes are renamed. Kept are what native code and
  Android find by name: the engine's bindings and their progress callbacks,
  the WhatsApp link's classes, and the manifest's components. The WhatsApp
  link's own rules kept the whole app until `whatsapp/build.sh` narrowed
  them. R8's mapping file goes into the bundle, so Play deobfuscates crash
  reports (and its "no deobfuscation file" warning goes). Tried on the
  emulator: a call transcribed, summarized and notified, and the WhatsApp
  link's session opened.
- AI-generated content: Play's policy (and its "report" button) doesn't cover
  apps that summarize content people wrote, or productivity apps that use AI
  as a feature. Neither changes here; check again if the app gets a chatbot.

## What's ready

In `~/Desktop/PerfectSpouse-Play/` (made on 14–15.10.2026; not in the repo):

| File | For |
|---|---|
| `easylife-0.3-3.aab` | the bundle to upload now (versionCode 3, versionName 0.3), signed with the upload key: named EasyLife, R8, and 15.10's fixes (BUGS.md 13–17). Code 2 was taken by a 0.2 uploaded before the rename. |
| `shamti-lev-0.1-1.aab` | the first bundle (versionCode 1), uploaded on 14.10 |
| `graphics/icon-512.png` | App icon (512×512, 32-bit PNG) |
| `graphics/feature-graphic-1024x500.png` | Feature graphic, "IFocus" (the ones before it, "EasyLife" and "שמתי לב", are kept beside it) |
| `screenshots/1-…5-….png` | Phone screenshots (1080×1920), of made-up demo data on the emulator |
| `listing/*.txt` | App name, short and full description, release notes (Hebrew): `release-notes.txt` is the latest version's (0.9.17), each earlier one in `release-notes-<version>.txt` |
| `foreground-service-video.mp4` | The foreground service declaration's video (40 s, demo data on the emulator): upload to YouTube as Unlisted |
| `microphone-service-video.mp4` | The microphone service's video for the same declaration (46 s, 0.9.34 on the emulator, English captions, the request's sound): upload to YouTube as Unlisted |
| `privacy.html` | The privacy policy, as published at https://github.com/tpinchasi/general/blob/main/perfect-spouse/privacy.md |

**The upload key:** `~/.android/perfect-spouse-upload.jks`, alias `upload`;
its password is in `~/.gradle/gradle.properties` (only on this Mac). Back
both up somewhere safe. SHA-256 of its certificate:
`5F:DD:56:1D:43:BA:5E:B6:30:DB:D3:D3:16:4C:0C:0A:3A:23:21:71:AC:08:B7:5B:0A:6F:1F:BD:8B:27:ED:7B`.

**A new version:** raise `versionCode` (and `versionName`) in
`app/build.gradle.kts`, then `./gradlew bundlePlayRelease`; the bundle is
`app/build/outputs/bundle/playRelease/app-play-release.aab`.

**Uploading a new version** (0.3 on 15.10.2026): Test and release → Testing
→ Closed testing → the track → Create new release → upload the `.aab`
(Play keeps signing it with the same app signing key) → release name "0.3
(3)" → release notes from `listing/release-notes.txt` → Next → Save →
Send for review. Testers get it as an update from Play, with their data
kept. Tried before uploading: installed from the bundle on the emulator as
Play would (bundletool, upload key, with the speech model's asset pack), a
call transcribed, summarized and notified.

**Trying a version on your own phone first** (0.4 on 15.10.2026), before
the closed testers get it: Internal testing. Your phone updates from Play,
with its data, and the closed testers stay where they are.
1. Test and release → Testing → Internal testing → Testers → create an
   email list with only your Gmail → Save. Copy the "Join on the web" link.
2. Create new release → upload `easylife-0.4-4.aab` → release name "0.4
   (4)" → release notes from `listing/release-notes.txt` → Next → Save →
   Start rollout to Internal testing. Usually ready within minutes.
3. On the phone, signed in with that Gmail: open the link → accept → Play
   Store → EasyLife → Update. A phone in both tracks gets the higher
   version, so it gets 0.4.
4. Once it's good: on the internal release, "Promote release" → Closed
   testing → Send for review.

**Straight onto your phone, with its data** (0.4 and 0.5, 15.10.2026): the
phone's copy is signed by Play, so a local build can't update it. After
uploading, App bundle explorer → the version → Downloads → "Signed,
universal APK"; installed over USB with `adb install -r -i
com.android.vending <apk>` (Play stays the installer).

From 0.9.41 the universal APK leaves out the speakers' NPU module, which
Play gives only to phones with its chip (`speakers/`; it isn't fused in,
since every chip's module has the same file names). On an S25 that APK
works, with the speakers on the CPU. For the phone's own set: App bundle
explorer → the version → Downloads → "Device APKs" for the phone's model
(a .zip of split APKs), installed with `adb install-multiple -r -i
com.android.vending <all the .apk files>`. Locally,
`bundletool extract-apks --device-spec` with `"deviceGroups":
["sm8750"]` shows what an S25 gets.

0.5 adds linking a family member to their contact; its release notes cover
everything since 0.3, for the closed testers, who are still on 0.3.

0.9.10 (20.10.2026), on top of 0.9.9: by voice, the model decides task or
event (no question; "להפוך לאירוע / למשימה" on any item), and listening
stops by itself once the user stops talking; the help can be asked aloud.
Sharing: invites by Google address only — the sheet is never open to
anyone with the link, and earlier groups' link access is closed; a
person's address is kept with them (picked with Android's email picker,
no contacts permission). A group's rule only suggests (a ticked list, a
line on בקרוב, a button on the summary's notification): 0.9.9 shared every
new item with a single group, whatever its rule. A group its owner deletes
is closed on the others' phones, who choose to keep or delete what came
from it. Clearer sharing errors (Google's reason). No new Android
permissions. Before publishing: the site's privacy page from PRIVACY.md
(`tools/pages.py`).

0.9.11 (20.10.2026), on top of 0.9.10: search for tasks and events (🔍 on
בקרוב and משימות): typed words at once, a question typed or said read by
the summary model into words, whom and days. By voice, "תוסיף לרשימת
השיפוץ…" goes to the user's own list of that name (it went to the shopping
list), with the lists a tap away. In the car or with a Bluetooth headset,
the voice button and the microphones listen through their microphone (the
phone's, in its holder, heard the car's music), and music pauses while it
listens. New permission: MODIFY_AUDIO_SETTINGS (normal, granted at install;
no declaration). PRIVACY.md: the microphone in search and help, and through
the car's. Before publishing: the site's privacy page (`tools/pages.py`).
Not uploaded: 0.9.12 came first.

0.9.12 (21.10.2026), on top of 0.9.11: the UX expert's review of 0.9.9
(101 notes): the tabs are אירועים, אנשי קשר and משימות; "כל האירועים" shows
events only; משימות has favourite tasks and task groups (the fixed lists),
and a task can be put in a group; one "שינוי מועד לתזכורת" on a task; the
first start fits the screen, without what Android will say; "מי ומה" stays
and asks first; no tours in the help; no source icons beside items; many
texts. No new permissions beyond 0.9.11's; the privacy page is 0.9.11's.

0.9.13 (21.10.2026), on top of 0.9.12: the family is the contacts marked
as family ("אשתי", "הבת שלי"…), with what they're called and their groups
in their settings; one without a phone is added from "להוסיף" and listed
with the contacts; the family list of before merges into the contacts by
itself. Only what's to do is notified: the new tasks and events
themselves (not the summary), a sheet to sign up in ("להירשם"); background
work is one quiet line (a new, least important channel). An event said
again in a chat (same time, other words) isn't added twice. A sign-up
sheet is offered with the family down in it already, saying for what. A
call read only in part as it went (42 s as its first 8 on the S25) is
read whole after hang-up, and one transcribed so before is offered whole
("לתמלל את כל השיחה", as a call cut at the limit).

0.9.14 (22.10.2026), on top of 0.9.13: only a task or an event created is
notified, and a task or an event when it's due (no more "מה שביקשת לדעת"
alerts, nor a change or a sheet by itself; "רק התראה על מה שביקשתי" is now
"רק מה שביקשתי לדעת", on the person's page only). Speakers are found
properly in calls of short turns (sherpa's window step back to 0.1), and a
call can be transcribed again from its menu ("לתמלל מחדש"). A chat with a
person is summarized after 5 minutes of quiet, a group after 30 (an hour
for both before). Tabs open at once (files kept parsed, the last view
shown while it's read). And what capturing round 2 found: a silent
recording isn't a task, "חד פעמי" back among the repeats, search finds
"חתונת" for "חתונה". No new permissions; the privacy page is 0.9.11's.

0.9.15 (22.10.2026), on top of 0.9.14: the speech model isn't in the bundle
any more (about 57 MB to download instead of 870, in every update): it's
downloaded on first start with the summary models, from
[tpinchasi/ivrit-whisper-large-v3-turbo-ggml-q8enc-q5dec](https://huggingface.co/tpinchasi/ivrit-whisper-large-v3-turbo-ggml-q8enc-q5dec).
An install with the asset pack (0.9.14 and before) loses it with the update
and downloads it by itself, without the app being opened
(MY_PACKAGE_REPLACED); tried on the emulator, 0.9.14's bundle → 0.9.15,
the file's SHA-256 the upload's, a call transcribed from it. A call before
it's in waits for it (it was marked as missing a part of the app), and the
voice button says it can listen once the download is over. No new
permissions. PRIVACY.md: the models downloaded are for transcribing too. Before publishing: the
site's privacy page (`tools/pages.py`).

0.9.16 (22.10.2026), on top of 0.9.15: what I send stays background
whatever it's called — a wedding's invitation sent as a picture, twice,
became "אירוע של הדר וטל" and "אירוע של הדוד" (the second read badly),
kept because my wife says "אירוע" herself and the rule counted that word
(`Chats.withoutSent`, now by the words that say which). "רק מה שביקשתי
לדעת" says it brings no tasks or events (its lines said "בלי תזכורות": the
user added "אירועים" to its text and waited for events). No new permissions;
the privacy page is 0.9.15's.

0.9.17 (22.10.2026), on top of 0.9.16: every task and event keeps why it
was made and the messages it came from — the model's "למה: …" on each
line (Chats.whyOf), and the messages sharing its words, a picture by what
was read in it (Chats.withSources) — shown by "מה יצר את האירוע?". Then a
second pass (Dedup): the events a summary proposes are set beside the
events saved on the same day, anyone's and the user's own, each with its
source, and the model says which are the same and gives one merged line;
a proposed event the same as a saved one isn't made (the saved one takes
the time or fuller name it lacked, and the sources), two proposed ones
become one; asked at temperature 0, and one left out of every group is
asked about on its own, yes or no. With that, a picture I send can make an event again (a
wedding's Save the Date, forwarded to my wife, made three events beside
the user's own, 22.10.2026); tasks from what I send stay out. A live call
is finished at the length its own index says, waited for up to 10 s
(MediaStore's was 0 right after hang-up: a 13-second call was cut at what
was read live, and offered whole later). No new permissions; the privacy
page is 0.9.15's.

0.9.9 (19.10.2026), on top of 0.9.8: sharing with up to four groups — a
task, an event, the shopping list or a list, picked ("לשתף עם…", or said),
or taken by a group's rule — kept in step both ways through a sheet in the
owner's Google Drive (README: "Sharing with groups"); joining by a QR code
or a link. Needs the Drive API and the `drive.file` scope in the Cloud
console ("For sharing groups" above). Tried by unit tests and the screens
on the emulator; not yet on two phones. No new Android permissions.

0.9.8 (19.10.2026), on top of 0.9.7: events and tasks are notified
differently (an event that morning and an hour before; a task whose time
was said, then and 15 minutes before; a task without one only if the user
asks, "להזכיר לי"), with both leads in Settings and per item; voice makes
a task or an event; and "עזרה": "איך…?" answered from the help (by the
on-device model, once it's in), "קח אותי לשם", and tours of Settings and of
a person's settings. Tried on the emulator (README: "Events and tasks,
notified differently", "Help"). No new permissions.

0.9.7 (19.10.2026), on top of 0.9.6: calls are transcribed only to their
first 5 minutes by default (Settings → "שיחות", 2–30 minutes or all); the
rest of one can be asked for from its page, or from בקרוב's line of the
last 48 hours' cut calls, with a word about heat and battery for a long
rest and "בזמן טעינה". How senders that nobody chose are read (until
blocked) is now said in Settings, under "שירותים", and once in the first
service notification. Tried on the emulator (README: "Only the start of a
call"). No new permissions.

0.9.6 (18.10.2026), on top of 0.9.5: a WhatsApp call (or another app's)
was taken for a phone call: the app waited for its recording, which never
comes, and then said "the last call wasn't recorded" (on the S25, after a
WhatsApp call at 21:51). Now only the phone's own calls are followed.
Tried: a SIM call on the emulator is still followed; the S25's WhatsApp
calls are "self-managed" in Telecom, which is what's left out. No new
permissions.

0.9.5 (18.10.2026), on top of 0.9.4: a call with no one followed no longer
holds the app until it ends (its recording ends the live session within
seconds; with Samsung's auto-record off, none starts), and a sync icon
beside the gear, on every tab, opens "מה קורה עכשיו" while the app works.
Tried on the emulator, made to pass as a Samsung for the test: a call
with an unknown number ended its session 2 seconds after its recording
appeared, mid-call; רונית's was transcribed during the call; the icon
showed and opened the screen. Its release notes repeat 0.9.4's, in case
0.9.4 isn't uploaded. No new permissions.

0.9.4 (18.10.2026), on top of 0.9.3: a person's page crashed when a
chat had two summaries of the same messages (חיים שלי's, on the S25); a
summary is notified only if it brought a reminder or an event, or changed
one. Tried: the crash reproduced on the emulator, and gone with the fix.
No new permissions.

0.9.3 (18.10.2026), on top of 0.9.2: the app is called **IFocus** (change
the store listing's name, feature graphic and full description with it:
`listing/title.txt`, `graphics/feature-graphic-1024x500.png`,
`listing/full-description.txt`); events into the user's calendar,
automatically per person or group, kept in sync (README: "Events in your
calendar"); signing up in a shared sheet (README: "Signing up in a shared
sheet"). New permissions: READ_CALENDAR and WRITE_CALENDAR (see "Data
safety"; asked only when the calendar is turned on). Signing up writes in
the sheet only after "Google sign-in" below is set up, and then only for
its test users; everyone else gets the sheet opened with their name copied.
The privacy policy was updated and published (tpinchasi/general, 8bc6008).
What's been tried: the calendar end to end on the emulator (added, moved,
deleted, deleted in the calendar); the sign-up up to Google's screen. Not
yet tried: writing in a real sheet; the calendar with a real Google account.

0.9.2 (18.10.2026), on top of 0.9.1: Word, Excel and PowerPoint files
read on the phone; Google Docs, Sheets and Slides links opened when anyone
with the link may, a sheet's rows naming the family only going into a
summary; pictures, documents, links and text shared into the app from any
app, for a chosen person or group (README: "Documents, Google links, and
sharing into the app"); history asked for before the summary model is in
waits for it; dark mode's missing text (Samsung's power saving). Adds a
share target for pictures, PDFs and Office files, and opening Google links
(see "Data safety": the answers stay). What's been tried: on the emulator
from the Play build, a sheet's link, a shared Word file, a shared Slides
link, a missing document; the sheet's rows against the model on the Mac.
Not yet tried: a real class sheet.

0.9.1 (17.10.2026), on top of 0.9: what someone is to the user (אשתי, עמית/ה
לעבודה, הורי הכיתה…) sets their settings by default, and "מה יגיע אליך"
says what will come of them, with nothing switched unseen (README:
"Screens", person); fixed lists that fill themselves by what the user says
goes on them; following someone by the name their emails come from; what
the user says on a call kept as background, not their tasks; the name kept
as it's typed in first start, with the voice offered under it; WhatsApp read
directly offered on בקרוב; asking again for a permission refused once or
dismissed (Android's question, not its settings page); one vocabulary
across the app, the designer's; and short voice reminders transcribed with
a short window (README: "Voice reminders"). What's been tried: all of it on
the emulator from the Play build, the lists' question also on the Mac with
the app's model. Not yet tried: the call change against the model on a real
call.

0.9 (17.10.2026) brings the designer's screens: first start in 4 screens,
three tabs (בקרוב, אנשים, משימות), fixed lists, the mic's new flows, a
person's settings in one sheet, a tour (README: "First start", "Screens");
other phones' call recorders, and recordings shared from Google's Phone app
(README: "Other phones"); repeating reminders; stopping and removing work
("מה קורה עכשיו"); delivery SMS; and the 8GB-phone memory change (ROADMAP §8).
What's been tried: the screens and the other phones' recorders on the
emulator, from the Play build. Not yet tried in the app on a phone: the
memory change (measured with `llama-bench` on the S24 and the S25 Ultra),
and other makers' recorders (none to hand). 0.9 has everything in 0.8, so
0.8 needn't be uploaded.

0.8 brings in the smaller pictures part (560MB instead of 0.99GB, reading a
picture in under 40 seconds instead of about 3 minutes; branch
`perfect-spouse-smaller-model`). A phone updated from Play keeps using its
old files, downloads the new ones over Wi-Fi right after the update, and
deletes each old file once its replacement is in. And the permissions
overview no longer looks like a checklist (BUGS.md, bug 21). Tried on the
emulator from the Play build: 0.7 with Google's old pictures file, updated
to 0.8; the new file downloaded in under a minute without the app being
opened, the old one was deleted, and an invitation picture became its event
and its RSVP reminder. 0.8 has everything in 0.7, so 0.7 needn't be uploaded.

0.7 adds "רק התראה על מה שחשוב לי" (README: "Only what you asked to know"),
and the cores rule: three quarters of them for new work, a quarter for work
from before (6 and 2 on the S25 Ultra).

0.6 brings in the smaller summary model (4.2GB instead of 5.15GB; branch
`perfect-spouse-smaller-model`), which phones with the old one download in
the background and then switch to; and new calls and chats no longer wait
behind work from before (BUGS.md, bug 19). Tried on the emulator from the
Play build: the swap (7.5 minutes to download, the old file deleted), then a
chat summarized with the new model.

0.4 asks for no new permissions, and the Data safety form stays as it is:
the voice reminder records on the phone (RECORD_AUDIO was already there);
Gmail, the shopping list and family members are read and kept on the phone.
Tried before uploading: the bundle installed on the emulator as Play would
(bundletool, upload key); setup, the shopping tab (items added, kept after a
restart), the voice sheet recording, and the family section, with R8 on.

## In the Play Console, field by field

### Create app
- **App name:** IFocus (from 0.9.3; EasyLife before)
- **Default language:** Hebrew – iw-IL
- **App or game:** App · **Free or paid:** Free
- Tick the Developer Program Policies and US export laws declarations.

### Store settings (Grow → Store presence → Store settings)
- **App category:** Productivity
- **Tags:** Productivity, Personal assistant (or the closest offered)
- **Contact details:** your email (required); website and phone optional.

### Main store listing (Grow → Store presence → Main store listing)
- **App name:** `listing/title.txt`: IFocus (EasyLife's is kept as `title-easylife.txt`). Change it in Main store listing when 0.9.3 goes up, with the feature graphic and the full description (`full-description.txt`)
- **Short description:** `listing/short-description.txt` (67 of 80)
- **Full description:** `listing/full-description.txt` (1,307 of 4,000)
- **App icon:** `graphics/icon-512.png`
- **Feature graphic:** `graphics/feature-graphic-1024x500.png`
- **Phone screenshots:** the five in `screenshots/`, in order.
- Tablet screenshots, video: optional; leave empty.

### App content (Policy → App content)
- **Privacy policy:** https://github.com/tpinchasi/general/blob/main/perfect-spouse/privacy.md
- **App access:** All functionality is available without any access
  restrictions (there's no login).
- **Ads:** No, my app does not contain ads.
- **Content rating:** start the questionnaire; email: yours; category: All
  Other App Types. Answer No to everything: violence, sexuality, language,
  controlled substances, crude humor, gambling; users interacting or sharing
  content with each other (the app only reads the user's own messages); sharing
  location; buying digital goods. Expect Everyone / 3+.
- **Target audience and content:** 18 and over only. Appeals to children:
  No.
- **News apps:** No. **Government apps:** No.
- **Financial features:** My app doesn't provide any financial features.
- **Health apps:** My app does not have any health features.
- **Advertising ID:** No (no ads or analytics SDKs; the manifest has no
  AD_ID permission).
- **Data safety:** see the next section.
- **Foreground service permissions:** see below.

### Data safety
Everything the app reads (calls, messages, pictures, notes) is processed and
kept on the phone: Google's form doesn't count that as collected. What leaves
the phone, only if the user links WhatsApp directly: the phone number,
sent to WhatsApp to link; messages to and from WhatsApp are end-to-end
encrypted, which the form doesn't count either. So:
- **Does your app collect or share any of the required user data types?** Yes.
- **Is all of the user data collected by your app encrypted in transit?** Yes.
- **Which of the following methods of account creation does your app
  support?** My app does not allow users to create an account.
- **Data deletion:** users can delete their data in the app (Settings →
  "למחוק את כל המידע"; unlinking WhatsApp); it's all deleted with the app.
- **Data types:** Personal info → **Phone number** only:
  - Collected: yes · Shared: no (sent to WhatsApp at the user's own request)
  - Processed ephemerally: no
  - Required or optional: Optional (only to link WhatsApp)
  - Purpose: App functionality
- Every other type (messages, audio, photos, contacts, calendar, location,
  app activity, device IDs): not collected.

**From 0.9.3, the calendar:** the app asks for the calendar
(READ_CALENDAR, WRITE_CALENDAR; not restricted by Play, no declaration) to
add events to the calendars the user picks, and keep them up to date. It
writes on the phone; the calendar's own app syncs it to the user's account.
Nothing reaches us: Calendar events stay "not collected".

**Since 0.9.2, Google links:** the app opens Google Docs, Sheets and Slides
links found in messages, when anyone with the link may open them (Settings
switch, on by default). It downloads the document from Google with no
account and sends nothing of the user's. Only the document's address goes
out, as when a browser opens a link. That's not "collected" or "shared" by
the form's definitions, so the answers above stay. The privacy policy
(`perfect-spouse/privacy.md` in tpinchasi/general) should say it in a line.

If you'd rather declare nothing collected, that's defensible too (the number
goes to WhatsApp, at the user's request), but declaring it is the safer side
of Google's review.

### Foreground service permissions
The service that transcribes and summarizes runs in the foreground, with a
progress notification and a stop button: `specialUse` on Android 14+,
`dataSync` before.
- **specialUse:** "Transcribes the user's call recordings and summarizes their
  chosen contacts' WhatsApp and SMS messages, entirely on the device, with a
  local AI model. It starts when a call ends or a conversation goes quiet,
  shows a progress notification with a stop button, and takes a few minutes.
  It can't be deferred (the user expects the summary and its reminders soon
  after the call), and interrupted, the work is lost."
- **dataSync:** "The same work on Android 10–13."
- **Video:** both ask for one: `foreground-service-video.mp4` (re-summarizing
  a demo chat on the emulator: the progress notification with its "לעצור"
  button while on the home screen, then the summary). Upload it to YouTube as
  Unlisted and give its link in both.
- **microphone** (0.9.31, `ListenService`; the declaration form asks for it
  once the bundle has `FOREGROUND_SERVICE_MICROPHONE`): "Only when the user
  turns on 'Requests said aloud' (בקשות בקול) in Settings, the app listens at
  home for sentences that start with the user's name, said by family members
  the user chose and enrolled, and turns their requests into the user's
  tasks, entirely on the device with a local speech model. It has to go on
  in the background, because requests come at any moment. A persistent
  notification shows it, with a 'Stop listening' button; it can be limited
  to set hours, and it pauses during calls. Audio is processed in memory and
  is never stored or sent; only a request's words are kept, as the task."
  On 30.10.2026 the form asked only for the task and a video (the
  description wasn't required). **Task: "Background audio input"** (the
  other choice is "Other").
- **Video for the microphone:** `microphone-service-video.mp4`. It shows Settings → בקשות
  בקול turned on, the standing notification ("בקשות בקול · מקשיב",
  "להפסיק להקשיב"), and a request said by an enrolled voice (the sound is in
  the video). Then the "משימה חדשה" notification and the task sheet, and
  listening stopped from the notification. The emulator's microphone is
  silent, so the capture APK plays a WAV into the service instead: macOS's
  Carmit saying "היי יונתן, אני צריכה שתוריד את הזבל" (a temporary patch,
  never committed, as for the other emulator captures). The video's first
  caption says so.
- **Data safety:** no change. Audio and voiceprints never leave the phone,
  so nothing is "collected" in Play's sense.

### Closed testing (Test and release → Testing → Closed testing)
1. Create a track (or use "Closed testing – Alpha"); countries: Israel.
2. **Testers:** an email list with at least 12 Gmail accounts (yours too);
   feedback: your email.
3. **Create release:** Play App Signing: accept the Google-generated app
   signing key. Upload `shamti-lev-0.1-1.aab`. Release name: 0.1 (1).
   Release notes: `listing/release-notes.txt`.
4. Save → Review release → Start rollout to Closed testing. Google reviews it
   (a few days for a new app).
5. Send testers the opt-in link (on the track's Testers tab). Each must opt
   in and install from Play, and stay opted in **14 days in a row**; then,
   on the Dashboard, **Apply for production**.

Testers' phones: the app is for arm64 phones with Android 10+, and needs
about 6.1 GB free for its models (5.6 GB, and room to spare; 5.3 GB
before 0.9.15, when the speech model came with the app). A phone with
the earlier models needs the same free beside them while the new ones
download; then the old ones are deleted, which frees 6.1 GB.

## Google sign-in (signing up in shared sheets, sharing groups)

From 0.9.3, "לרשום" in a shared sheet writes the user's name into it with
their Google account's permission (`GoogleAccess`, `GoogleSheets`); from
0.9.9, sharing groups keep their sheet in the owner's Drive (`Sharing`,
`SharedSheets`). Until 0.9.17 the permission asked was "see, edit, create
and delete all your Google Sheets" (`…/auth/spreadsheets`), a *sensitive*
scope, and Google's review (23.10.2026) asked for the narrower one instead.
From 0.9.18 the only scope is Drive's per-file one,
`https://www.googleapis.com/auth/drive.file` — not sensitive: no scope
review, no "Google hasn't verified this app" screen, no 100-user cap. It
covers the files the app makes (a group's sheet) and the files the user picks
for it on Google's own screen: the Google Picker for Android
(`GoogleAccess.pick`: Play services' `AuthorizationRequest` with
`PICKER_OAUTH_TRIGGER` and `PICKER_FILE_IDS`, play-services-auth 21.6+).
The first "לרשום" in a sheet, or joining a group, shows Google's consent
screen with that one sheet to pick; picked, the token covers it from then on
(the phone remembers which, `GoogleAccess.granted`); refused later, the
picker shows again. A sheet shared "anyone with the link", owned by someone
else and never opened by the user, does show up there (tried on the S25,
23.10.2026). The Sheets API takes the `drive.file` token.

**Setting it up (once, in the Google Cloud console, with your account):**
1. https://console.cloud.google.com → project picker → **New project** →
   name: `IFocus` → Create. No billing account is needed.
2. **APIs & Services → Library** → **Enable** "Google Sheets API", "Google
   Drive API" and "Google Picker API".
3. **Google Auth Platform** (https://console.cloud.google.com/auth/overview)
   → **Get started**: app name `IFocus`; user support email: yours;
   audience: **External**; contact email: yours → Create.
4. **Audience → Test users → Add users**: your Gmail, and anyone else who
   should try it (up to 100), while the publishing status is **Testing**.
5. **Data Access → Add or remove scopes** → `.../auth/drive.file` ("See,
   edit, create and delete only the specific Google Drive files you use with
   this app") → tick it → Update → **Save**. Nothing else: `spreadsheets`
   came out on 23.10.2026.
6. **Clients → Create client → Android**, package name
   `io.github.tpinchasi.perfectspouse`, one client for each signing
   certificate:
   - `IFocus (Play)`, Play's app signing key: SHA-1
     `C7:60:B2:F4:47:D0:B0:FF:44:49:49:0D:D4:4A:F0:D6:C4:9C:F5:DC`
     (read from Play's 0.9.1 APK; the same as Play Console → App integrity →
     App signing key certificate);
   - `IFocus (upload key)`, for the emulator's builds: SHA-1
     `83:3B:9F:33:17:5A:35:53:00:FF:25:9F:4E:B4:9E:E9:92:F8:84:17`;
   - optionally, `IFocus (full)`, the sideloaded version (`deploy.sh`,
     signed with the debug key): SHA-1
     `1E:D1:E1:DB:6E:25:25:E5:5A:0D:C4:B3:E9:33:E7:D2:CA:9D:43:69`.

Nothing goes back into the app: Google matches an Android client by the
package name and the certificate.

**Trying it:** a sheet owned by *another* account, Share → General access
→ "Anyone with the link" → **Editor**, its link in a WhatsApp chat the phone
follows; on that person's page, "לסכם מחדש → היום" reads the link; then
"להירשם" → a row → "לרשום": Google's screen with the sheet to pick → the
name in the sheet → "לבטל". For groups: two phones, two accounts; the one
joining gets the picker with the group's sheet. The calltest AVD's Play
services (mid-2024) is older than the picker flow: try on a phone, from a
Play upload (PLAY.md: "A new version").

**While it's in Testing:** only the listed test users can give the
permission (anyone else is blocked on Google's screen; the app then offers
opening the sheet with the name copied), and it lasts 7 days, then Google
asks again. **Audience → Publish app** ends both.

**Data safety:** the sheet's cells go from the phone to Google, the user's
own data to its own place, on the user's tap; what the user shares with a
group goes to their own Drive and to the members they invite, at their
direction. Nothing reaches us. Play counts a transfer the user starts, to
people they choose, as not "shared"; the answers can stay.

**Google's review — where it stands (23.10.2026).** The app's site is
https://tpinchasi.github.io/ (repo `tpinchasi/tpinchasi.github.io`, GitHub
Pages; `privacy.html` and `terms.html` are made from PRIVACY.md and TERMS.md
by its `tools/pages.py`; the policy's copy in tpinchasi/general is kept the
same). Branding and the `spreadsheets` scope were submitted on 18–21.10.2026
with a demo video (`~/Desktop/PerfectSpouse-Play/ifocus-sheets-scope-demo.mp4`,
no longer needed). Google's answer, 23.10.2026: (1) the home page and privacy
policy must be on a domain we own — github.io counts as third-party hosting;
(2) use `drive.file` with the Picker instead of `spreadsheets` ("UI
preferences or client library limitations alone are not valid policy
exceptions"). (2) is done in 0.9.18. What's left:
1. **Cloud console → Data Access:** remove `.../auth/spreadsheets`; keep
   `drive.file`. (Google: don't remove *approved* scopes — none were.)
2. **A domain of our own:** GitHub Pages → Settings → Custom domain (a
   `CNAME` file in the site's repo; at the registrar, `A` records to GitHub
   Pages' IPs, or a `CNAME` to `tpinchasi.github.io` for `www`), Enforce
   HTTPS; Search Console → **Domain** property (a DNS `TXT` record);
   **Branding** → home page, privacy policy, terms and the authorized domain
   on it → Verify → Publish; Play Console's privacy URL and website; the
   app's `Sharing.JOIN_URL`, the manifest's App Links host and
   `.well-known/assetlinks.json` on the new domain (github.io redirects the
   old links).
3. **Reply to Google's email**, after 1 and 2:

   > Confirming narrower scopes.
   >
   > IFocus now requests only https://www.googleapis.com/auth/drive.file.
   > The https://www.googleapis.com/auth/spreadsheets scope has been removed
   > from the application code and from the Cloud Console project; it was
   > never approved. The app uses the Google Picker flow for Android
   > (PICKER_OAUTH_TRIGGER with PICKER_FILE_IDS) so the user grants access to
   > the one spreadsheet they are signing up in, or the one sheet of a
   > sharing group they join.
   >
   > Domain: the home page and privacy policy have moved to a domain we own
   > and have verified in Search Console: home page https://<domain>/,
   > privacy policy https://<domain>/privacy.html, terms of service
   > https://<domain>/terms.html. The branding in the Cloud Console has been
   > updated and resubmitted.

4. **Release 0.9.18 or later to everyone**, so new users are asked for
   `drive.file` only. Those who already gave `spreadsheets` keep working;
   the app doesn't ask for it again.

## Gmail: Google's review

From 0.9.37, Settings → "SMS ומיילים" → "מיילים מלאים מ-Gmail" (off by
default) reads whole emails and their attachments by the Gmail API
(`Gmail.kt`; README, "Gmail"). The scope is
`https://www.googleapis.com/auth/gmail.readonly` ("Read all resources and
their metadata—no write operations"). It is **restricted**: every Gmail
scope that can read a message's body is. Without the review, Google shows
"Google hasn't verified this app" before its consent screen, and at most 100
users can connect. People the developer knows personally don't need the
review at all.

**What Google asks (researched 4.11.2026):**
- **Restricted-scope verification:** branding on a domain we own (the same
  blocker as the Drive review above), a privacy policy that says what's read
  and the Limited Use statement (PRIVACY.md, from 0.9.37), a demo video and a
  justification. It takes several weeks.
- **Is this use allowed?** Gmail's policy lists "Productivity: applications
  that enhance the email experience for productivity purposes", with
  "providing generative AI summaries" as an example. That is this.
- **A security assessment (CASA)?** Google words this two ways:
  - The Gmail scopes page and the restricted-scope page: "If you store or
    transmit restricted scope data on servers, then you need to complete a
    security assessment". IFocus has no server, and Gmail's data never leaves
    the phone.
  - The help article (support.google.com/cloud/answer/13465431): every app
    with restricted scopes, yearly.
  - In 2019 Google exempted "local client" apps.
  - Google's Trust & Safety team decides at the end, and contacts us if
    it's needed. If it is, Google sets the level by user count and scopes:
    - AL1, a scan we run that a lab validates: TAC Security about
      $675–1,800 a year, 1–3 weeks.
    - AL2, a lab's pentest: about $4,500–8,000.
- **Play's Data safety:** no change. The emails are processed on the phone
  only, which Play doesn't count as collected.

**Steps (Google Cloud console, project `ifocus-512011`, your account):**
1. **APIs & Services → Library** → "Gmail API" → **Enable**.
2. **Google Auth Platform → Data Access → Add or remove scopes** → filter
   `gmail.readonly` → tick it → Update → **Save**. From then on, connecting
   works for anyone, with the "unverified" screen first. Try it on the S25.
3. **The domain** (above, "Google's review — where it stands", step 2): no
   review moves without it. **Branding** → home page, privacy policy and
   terms on it → Verify → Publish. The site's privacy page must be the
   0.9.37 text (tpinchasi.github.io, `privacy.html`).
4. **The demo video** (YouTube, unlisted), in English, on the phone or the
   emulator with a second Google account. It has to show:
   - Settings → "מיילים מלאים מ-Gmail" turned on;
   - Google's screen with the app's name and "Read all resources and their
     metadata", and Allow;
   - "מחובר · <account>";
   - an email with a PDF sent to that account;
   - its summary and reminder in the app, with the PDF read;
   - "לנתק".
   English captions say each step, like the Sheets video. **Made 4.11.2026:**
   `~/Desktop/PerfectSpouse-Play/gmail-scope-demo.mp4` (103 s). It was
   made on the calltest emulator with tpincha@gmail.com: connecting with
   Google's unverified and consent screens; an email with a PDF from the
   main account; the event notification, the summary, the PDF read and the
   emails; "לנתק". Upload it to YouTube as Unlisted.
5. **Verification Center → Prepare for verification** → the scope's
   justification:

   > IFocus is an Android app that summarizes the user's own messages and
   > emails with the people they choose, and turns what they were asked to do
   > (appointments, payments, deadlines) into reminders. Summaries are made by
   > an AI model that runs entirely on the phone. The user turns Gmail on in
   > Settings (it is off by default); with gmail.readonly the app then
   > downloads new inbox emails and their attachments (e.g. a PDF invitation)
   > straight from Gmail to the phone, reads them there, and shows the summary
   > and reminders. No narrower scope gives a message's body and attachments:
   > gmail.metadata has no body, and the add-on scopes work only inside Gmail.
   > The app never sends, changes or deletes mail. No Gmail data leaves the
   > device: we have no server, nothing is sent to us or any third party, it
   > is never used for ads or AI training, and no person reads it.

   (852 characters.) "What features will you use?": **Productivity**
   ("enhance the email experience… generative AI summaries"). Then the video's
   link → Submit.
6. **If Google asks for the security assessment,** answer first that IFocus
   is a local client:
   > IFocus has no server. Gmail data is downloaded by the app directly
   > from Google to the user's phone, processed there by an on-device model,
   > and stored only in the app's private storage on the phone. Nothing is
   > transmitted to the developer or any third party.

   Ask whether the assessment still applies. If it does, choose an
   assessor from appdefensealliance.dev/casa (TAC Security is the cheapest).

## Gmail: Google's answer of 10.11.2026, and the reply

The restricted-scope review was submitted with the site on a domain of our
own: https://clearviews.ai/ifocus/ (home), `/ifocus/privacy`, `/ifocus/terms`
— the three self-contained pages of `~/Desktop/PerfectSpouse-Play/site-upload`
(the site repo's `tools/standalone.py`), uploaded by hand. Google's Third-Party
Data Safety Team answered on 10.11.2026 (project 1033900899159,
`ifocus-512011`) with five items:

1. **The privacy policy names no data protection mechanisms.** Added the same
   day: PRIVACY.md, "How your data is protected" (on-device only, Android's
   sandbox and file encryption, HTTPS only, the token held by Play services,
   a week's retention, deletion, no transfer). The site's `privacy.html` and
   `site-upload/privacy.html` are remade; **upload `site-upload/privacy.html`
   to clearviews.ai** before replying.
2. **The justification doesn't say why `gmail.readonly`, or why nothing
   narrower.** The new one, for Data Access → "How will the scopes be used?"
   (996 of 1000 characters):

   > IFocus (Android) turns the user's messages and emails into summaries, reminders and calendar events, using an AI model that runs on the phone. What the user gets from gmail.readonly, only after turning on "Full emails from Gmail" in Settings (off by default): (1) every new inbox email is read in full, so its summary, tasks and events come from the whole body, not a notification's first lines; (2) attachments (PDF, Office, pictures) are read, e.g. an invitation's date and place; (3) emails Gmail shows no notification for (bills, appointments) become reminders; (4) the sender's address ties the email to a person the user follows. API calls: users.getProfile, history.list (INBOX, messageAdded), messages.get (full), attachments.get. Narrower scopes can't do this: gmail.metadata returns no body or attachments, gmail.addons.* work only inside a Gmail add-on, and there is no per-message scope. The app never sends, changes or deletes mail. No Gmail data leaves the phone; we have no server.

3. **Scope discrepancy.** Checked on 10.11.2026: the console's Data Access
   lists exactly `drive.file` (non-sensitive) and `gmail.readonly`
   (restricted), and the code asks for exactly these (`GoogleAccess.DRIVE_FILE`,
   `Gmail.SCOPE`), each on its own, when its feature is first used. The first
   video showed only Gmail's consent screen, so `drive.file` was never seen:
   the new video shows both.
4. **A new demo video**, showing all of it. **Made 10.11.2026:**
   `~/Desktop/PerfectSpouse-Play/ifocus-scopes-demo.mp4` (6:24, 1920×1080;
   upload to YouTube as Unlisted). The phone is on the left; a panel on the
   right says each step in English and translates every Hebrew label and
   text on the phone, since the reviewers don't read Hebrew. It shows:
   - Settings → "מיילים מלאים מ-Gmail" turned on; Google's unverified
     screen; the consent screen with **"See access details" opened**
     (view / search email messages, view settings); Continue; "מחובר";
   - a card with the test email and its PDF in English, and why a
     notification's first lines aren't enough;
   - the notification "אירוע חדש: הצגה של כיתה ד'2 בבית הספר · 25.11 ב-18:00",
     the summary with the dates from the body, the event on the sender's
     page, the PDF's text, the email in full;
   - `drive.file`: a new sharing group, Google's "additional access" screen
     with its details opened, and "1 service" opened (it lists Gmail's
     access: both scopes on one screen); Continue; the group;
   - "לנתק".
   Recorded on the calltest emulator (0.9.41) with tpincha@gmail.com; the
   emails were sent from the main account. The recordings, the scripts
   (`sceneA.py`…, `make.py`, `build.py`: ffmpeg + PIL) and the test emails are
   in `~/Desktop/PerfectSpouse-Play/scopes-demo-kit/`. What was learned:
   - **English emails don't demo well**: the app is built for Hebrew. An
     English email gave a wrong date ("next week" became Monday), or no
     event at all. The demo's email is in Hebrew, translated in the panel.
   - To see Google's screens again, IFocus's access has to be removed in
     the test account (myaccount.google.com/connections → IFocus → Delete
     all): the emulator's old Play services reconnects silently otherwise.
   - A sender must be followed (אנשי קשר → להוסיף → ממיילים) for all their
     emails to be read; from others, only appointments, payments, deadlines.
   - `cmd jobscheduler run -f <pkg> 6` reads Gmail now; the same with
     ChatSummaryJob's id summarizes now.
   - Not shown: the picker for a sign-up sheet (a phone only); Gmail's own
     inbox afterwards (nothing to show: read-only).
5. **Test credentials and steps.** The app has no accounts or login of its
   own; the reviewer needs the app (it's in closed testing) and any Google
   account. The steps, with each Hebrew label translated, are in the reply.

**The reply** (to the same email, after the policy is uploaded, the
justification saved and the video on YouTube, unlisted):

> Hello,
>
> Thank you for the review of project 1033900899159 (ifocus-512011). Each
> item, in order:
>
> 1. Privacy policy. The policy now has a section on data protection, "How
>    your data is protected": https://clearviews.ai/ifocus/privacy
>    In short: IFocus has no servers. Gmail data is downloaded straight from
>    Google to the user's phone over HTTPS (TLS) only, processed there by an
>    on-device AI model, and kept only in the app's private storage, which is
>    sandboxed from other apps, encrypted by Android's file-based encryption
>    and excluded from cloud backup. The OAuth grant is held by Google Play
>    services; the app holds a short-lived access token in memory only.
>    Emails and attachments are deleted after a week; the user can disconnect
>    (which revokes the grant) or delete all data at any time. No Gmail data
>    is transferred to the developer or to any third party.
>
> 2. Scope justification, https://www.googleapis.com/auth/gmail.readonly.
>    IFocus is an Android app that turns the user's messages and emails into
>    summaries, reminders and calendar events, with an AI model that runs on
>    the phone. Gmail is off by default; the user turns on "Full emails from
>    Gmail" in Settings. From then on the user gets:
>    - a summary, tasks and events made from the whole body of each new inbox
>      email (messages.get, format=full), not only from the first lines a
>      notification shows;
>    - the content of attachments (PDF, Office files, pictures), for example
>      the date and place in a PDF invitation (messages.attachments.get);
>    - reminders from emails Gmail shows no notification for, such as bills
>      and appointments (history.list on INBOX, every 30 minutes);
>    - each email placed with the right person, by the sender's address.
>    This is the whole extent of the use: users.getProfile, history.list,
>    messages.get and attachments.get, read-only, for new inbox mail since
>    the user connected (not promotions, social, spam or sent mail).
>    Why nothing narrower works: gmail.metadata returns headers only, with no
>    body and no attachments, which are exactly what the feature reads;
>    gmail.addons.current.message.* scopes work only inside a Gmail add-on,
>    not in an Android app, and only for a message the user has open;
>    gmail.labels, gmail.send, gmail.compose and gmail.insert give no read
>    access. gmail.readonly is the narrowest scope that returns a message's
>    body and attachments, and the app needs no write access: it never
>    sends, changes or deletes mail.
>
> 3. Scope discrepancy. The Cloud Console's Data Access lists exactly two
>    scopes, and the app's code requests exactly these two:
>    https://www.googleapis.com/auth/drive.file (non-sensitive) and
>    https://www.googleapis.com/auth/gmail.readonly. The app requests each
>    one separately, when the user first uses its feature (incremental
>    authorization), so the Gmail consent screen shows gmail.readonly alone;
>    the first video showed only that screen. The new video shows both
>    consent screens, with the access details expanded.
>
> 4. Demo video: <YouTube link>
>    The app's interface is in Hebrew, so the video has an English panel
>    beside the phone that explains each step and translates every Hebrew
>    label and text on screen; Google's screens are in English. It shows:
>    the Gmail consent flow with "See access details" expanded; a test
>    email with a PDF attachment (translated); what the user gets from
>    gmail.readonly (a notification of a new event found in the email, the
>    summary written from the whole body, the attachment's text, the full
>    email); the drive.file consent flow with its details and "1 service"
>    expanded, so both scopes are visible; and disconnecting, which revokes
>    the access. The app requests no write or delete permission for Gmail,
>    so nothing changes in the Gmail account.
>
> 5. Testing. IFocus has no login or account of its own and no server-side
>    environment; it needs only a Google account on an Android phone
>    (Android 10 or later). The app: <Play testing link>.
>    The interface is in Hebrew and reads right to left; each label below
>    is given in Hebrew with its meaning. The app is built for Hebrew
>    messages, so please send the test email in Hebrew (text to paste is
>    below).
>    a. Install and open IFocus and go through the setup: tap the button at
>       the bottom of each screen, and allow the permissions Android asks
>       for. The app downloads its AI models (several GB, Wi-Fi advised).
>    b. Follow the sender of the test email: bottom bar → "אנשי קשר"
>       (Contacts) → "להוסיף" (Add, top left) → pick the contact. (A
>       sender not in the phone's contacts appears in that list under
>       "ממיילים", "From emails", after their first email arrives.)
>    c. Connect Gmail: on the home screen tap the gear icon (top left) →
>       scroll to the section "SMS ומיילים" (SMS and emails) → turn on the
>       switch "מיילים מלאים מ-Gmail" (Full emails from Gmail) → Google's
>       consent screen → Continue. Under the switch it now says "מחובר ·
>       <account>" (Connected).
>    d. From another account, send the connected account this email, with
>       any PDF attached:
>       Subject: ההצגה של כיתה ד׳2
>       Body: שלום, שתי בקשות לקראת ההצגה: תשלח בבקשה חולצה לבנה לבית הספר
>       עד יום חמישי, 19.11, ותאשר לי בבקשה עד יום שישי, 20.11, כמה מקומות
>       לשמור לכם. ההצגה תהיה ביום רביעי, 25.11, בשעה 18:00, באולם בית הספר.
>       (In English: "Two requests ahead of the play: please send a white
>       shirt to school by Thursday, 19.11, and please confirm to me by
>       Friday, 20.11, how many seats to keep for you. The play will be on
>       Wednesday, 25.11, at 18:00, in the school hall.")
>    e. A few minutes after the email arrives (the app reads it when
>       Gmail notifies of it, or within 30 minutes if Gmail shows no
>       notification, then summarizes it), IFocus shows a notification
>       starting "אירוע חדש" (New event) or "משימה חדשה" (New task). Tap
>       it: the summary opens; "להציג את ההודעות" (Show the messages) at its
>       bottom shows the full email and the text read from the PDF.
>    f. Drive (drive.file): Settings → section "שיתוף משימות ואירועים"
>       (Sharing tasks and events) → "קבוצה חדשה" (New group) → type a name
>       → "אישור" (OK) → Google's consent screen → Continue. The group's
>       page has "למחוק את הקבוצה" (Delete the group).
>    g. Disconnect: Settings → turn off "מיילים מלאים מ-Gmail" → "לנתק"
>       (Disconnect). This revokes the access at Google.
>
> Best regards,
> Tomer Pinchassi

**Still ours to do:** upload the policy page and the video (YouTube,
unlisted), paste the justification, give the reviewer a way to get the app
(the closed test takes only listed testers: an open-testing link, or Play's
internal app sharing link), send the reply.

### 13–14.11.2026: Google's second answer, and the fuller video

The reply went out on 11.11 with the video
(https://www.youtube.com/watch?v=62JbpDBGcaI, unlisted) and the Play
listing's link. Google answered on 13.11 with the same form letter, cut down
to the **Demo Video** item alone (the policy, the justification, the
discrepancy and the test credentials are no longer asked for). Where the
first letter named `gmail.readonly` it now says only "scopes": an unfilled
blank, so it doesn't say what was missing. The user asked back the same day
("what is missing?"); no answer yet.

What the first video didn't show, against their wording ("the maximum extent
of the user-facing features", "for write permissions, show the changes in the
user's Google account"): a task made from an email; an email with no Gmail
notification; anything done with `drive.file` past creating the group; the
file in Drive.

**The second video, made 14.11.2026:**
`~/Desktop/PerfectSpouse-Play/ifocus-scopes-demo-v2.mp4` (7:33; the kit's
`make2.py`). Still in English around the Hebrew app: the panel and the cards.
New in it, recorded on the emulator's 0.9.61:
- the notification "אירוע חדש ו-2 משימות חדשות" (the play, the shirt by
  Thursday, the seats by Friday), with no Gmail notification in the shade;
- the summary with its tasks and event; the sender's page with both tasks'
  reminders and the event;
- sharing one of the tasks with the group "Family" (the task's sheet →
  "שיתוף" → the group);
- Drive on the web, searched for "IFocus": the one sheet, "IFocus · Family",
  modified by the app; and a card on what `drive.file` covers.
The connecting, both consent screens and the disconnecting are the first
video's recordings (the same screens in 0.9.61). Still not shown: Google's
file picker for a sign-up sheet (a phone only), and the sheet's rows
(Chrome here may not open docs.google.com).

What was learned:
- **A long email's requests don't become tasks** (0.9.61, as in 0.9.41). The
  to-do check (`MessageTasks.toDo`) is asked about a task with the message it
  came from, but a source line holds only the email's first ~230 characters:
  with the requests further down, it answers "no" and the trail says "only to
  answer, or news — left out". The same email with the requests in its first
  lines made both tasks. A reviewer's own email will hit this: to fix in the
  app (the check should see the lines the task came from).
- The demo's email therefore opens with the two requests, and the play's
  date and place come last (text below, and in the reply's step d).
- The emulator's app data was backed up with `run-as … tar` before, the
  planted demo chats and group taken out for the recording, and put back
  after. Gmail was reconnected silently (Google still held the grant) and is
  left granted at Google; the test group was deleted, its sheet in the trash.

The demo's email (with הזמנה-להצגה.pdf attached; "יונתן" is the test
user's name in the app):

> Subject: ההצגה של כיתה ד׳2
>
> שלום יונתן,
> שתי בקשות לקראת ההצגה: תשלח בבקשה עם נועה חולצה לבנה חלקה לבית הספר עד
> יום חמישי, 19.11, ותאשר לי בבקשה עד יום שישי, 20.11, כמה מקומות לשמור
> לכם באולם.
> החזרות מתקדמות יפה מאוד והילדים נרגשים. תודה שעזרתם לצבוע את התפאורה
> בסוף השבוע שעבר, היא נראית נהדר על הבמה.
> ההצגה עצמה תהיה ביום רביעי, 25.11, בשעה 18:00, באולם בית הספר. ההזמנה
> המלאה של בית הספר מצורפת כקובץ PDF.
> תודה, ונתראה בהצגה,
> תומר

**The next reply** (after the user watches the video and uploads it to
YouTube, unlisted):

> Hello,
>
> Here is a new, fuller demonstration video: <YouTube link>
>
> It demonstrates both scopes the project requests, which are exactly the
> two configured in the Cloud Console:
>
> https://www.googleapis.com/auth/gmail.readonly: the OAuth consent screen
> with the access details expanded; a test email with a PDF attachment; and
> everything the user gets from it: a notification of the event and the two
> tasks found in the email (Gmail itself showed no notification for it), the
> summary written from the whole body, the tasks and the event with their
> reminders on the sender's page, the attachment's text, and the full email.
> The app reads only; it requests no write or delete permission for Gmail,
> so nothing changes in the Gmail account. gmail.metadata would return no
> body and no attachments, which are what the feature reads.
>
> https://www.googleapis.com/auth/drive.file: the consent screen with the
> access details and "1 service" expanded (both scopes on one screen);
> creating a sharing group; sharing a task with it; and the change in the
> user's Google account: Google Drive, showing the one Google Sheet the app
> created and modified. drive.file is the narrowest Drive scope.
>
> The app's interface is in Hebrew; an English panel beside the phone
> explains each step and translates every Hebrew label and text on screen.
>
> If something specific is still missing, please tell us which scope or
> which of the criteria it concerns.
>
> Best regards,
> Tomer Pinchassi

## Tried, and not yet

Tried on the emulator (Android 15), installed from the bundle as Play would
(bundletool, with the asset pack):
- It starts; it asks for none of the removed permissions; it targets API 36.
- Setup has no SMS step; exact alarms are asked; the WhatsApp media step opens
  Android's picker at WhatsApp's Media folder, and once allowed, it's done.
- The battery step opens Android's battery list for all apps.
- Settings shows no SMS item; direct WhatsApp is still offered.

Not tried yet:
- **Reading files through the picked folder** (no WhatsApp on the emulator):
  matching a voice message or picture to its file, on a phone with the Play
  version.
- **Live transcription during a call** reads the recording as it's made.
  Without all-files access, Android's audio permission should cover it.
- **The battery settings screen** differs on Samsung phones: the setup text
  may need adjusting.
- **Android 16 behaviour** (both versions now target it): the emulator runs
  Android 15. Your phone runs 16: install the full version with `deploy.sh`
  and use it for a day before uploading.
