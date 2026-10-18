# Publishing Perfect Spouse (EasyLife) on Google Play

The app is called **EasyLife** on the phone and in the store since 15.10.2026
(it was "שמתי לב"); "Perfect Spouse" is the project's name in this repo. The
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
| Hebrew speech model | in the APK | an install-time asset pack (`whispermodel/`) |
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
- Builds as an App Bundle. As measured with bundletool: the base downloads
  about 66 MB (Play's cap: 200 MB); the speech model, 810 MB, is an
  install-time asset pack (cap: 1.5 GB), installed with the app and read from
  its assets as before. About 820 MB in all.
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
| `graphics/feature-graphic-1024x500.png` | Feature graphic, "EasyLife" (the one before it, "שמתי לב", is kept beside it) |
| `screenshots/1-…5-….png` | Phone screenshots (1080×1920), of made-up demo data on the emulator |
| `listing/*.txt` | App name, short and full description, release notes (Hebrew): `release-notes.txt` is the latest version's (0.9.2), each earlier one in `release-notes-<version>.txt` |
| `foreground-service-video.mp4` | The foreground service declaration's video (40 s, demo data on the emulator): upload to YouTube as Unlisted |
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

0.5 adds linking a family member to their contact; its release notes cover
everything since 0.3, for the closed testers, who are still on 0.3.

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
- **App name:** EasyLife
- **Default language:** Hebrew – iw-IL
- **App or game:** App · **Free or paid:** Free
- Tick the Developer Program Policies and US export laws declarations.

### Store settings (Grow → Store presence → Store settings)
- **App category:** Productivity
- **Tags:** Productivity, Personal assistant (or the closest offered)
- **Contact details:** your email (required); website and phone optional.

### Main store listing (Grow → Store presence → Main store listing)
- **App name:** `listing/title.txt`: EasyLife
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
about 5.3 GB free for its models (4.8 GB, and room to spare). A phone with
the earlier models needs the same free beside them while the new ones
download; then the old ones are deleted, which frees 6.1 GB.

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
