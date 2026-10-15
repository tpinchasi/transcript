# Publishing Perfect Spouse (שמתי לב) on Google Play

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
- AI-generated content: Play's policy (and its "report" button) doesn't cover
  apps that summarize content people wrote, or productivity apps that use AI
  as a feature. Neither changes here; check again if the app gets a chatbot.

## What's ready

In `~/Desktop/PerfectSpouse-Play/` (made on 14.10.2026; not in the repo):

| File | For |
|---|---|
| `shamti-lev-0.1-1.aab` | the bundle to upload (versionCode 1, versionName 0.1), signed with the upload key |
| `graphics/icon-512.png` | App icon (512×512, 32-bit PNG) |
| `graphics/feature-graphic-1024x500.png` | Feature graphic |
| `screenshots/1-…5-….png` | Phone screenshots (1080×1920), of made-up demo data on the emulator |
| `listing/*.txt` | App name, short and full description, release notes (Hebrew) |
| `foreground-service-video.mp4` | The foreground service declaration's video (40 s, demo data on the emulator): upload to YouTube as Unlisted |
| `privacy.html` | The privacy policy, as published at https://github.com/tpinchasi/general/blob/main/perfect-spouse/privacy.md |

**The upload key:** `~/.android/perfect-spouse-upload.jks`, alias `upload`;
its password is in `~/.gradle/gradle.properties` (only on this Mac). Back
both up somewhere safe. SHA-256 of its certificate:
`5F:DD:56:1D:43:BA:5E:B6:30:DB:D3:D3:16:4C:0C:0A:3A:23:21:71:AC:08:B7:5B:0A:6F:1F:BD:8B:27:ED:7B`.

**A new version:** raise `versionCode` (and `versionName`) in
`app/build.gradle.kts`, then `./gradlew bundlePlayRelease`; the bundle is
`app/build/outputs/bundle/playRelease/app-play-release.aab`.

## In the Play Console, field by field

### Create app
- **App name:** שמתי לב
- **Default language:** Hebrew – iw-IL
- **App or game:** App · **Free or paid:** Free
- Tick the Developer Program Policies and US export laws declarations.

### Store settings (Grow → Store presence → Store settings)
- **App category:** Productivity
- **Tags:** Productivity, Personal assistant (or the closest offered)
- **Contact details:** your email (required); website and phone optional.

### Main store listing (Grow → Store presence → Main store listing)
- **App name:** `listing/title.txt`: שמתי לב: סיכומים ותזכורות (25 of 30)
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
about 6 GB free for its models.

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
