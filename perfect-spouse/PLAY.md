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

## What you do

### 1. Developer account
- Open one at play.google.com/console ($25 once, identity verification).
- A **personal** account (made after 13.11.2023) must first run a **closed
  test with at least 12 testers, opted in for 14 days in a row**, and then
  apply for production access. An **organization** account (needs a D-U-N-S
  number) doesn't.

### 2. Upload key (once)
Play signs the app it delivers (Play App Signing); you sign what you upload
with an upload key. Make it, outside the repo, and keep it and its password
safe (if lost, Play support can reset it):

```
keytool -genkeypair -v -keystore ~/perfect-spouse-upload.jks -alias upload \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then in `~/.gradle/gradle.properties` (never in the repo):

```
perfectSpouseUploadStore=/Users/<you>/perfect-spouse-upload.jks
perfectSpouseUploadAlias=upload
perfectSpouseUploadPassword=<the password>
```

### 3. Build the bundle
```
./gradlew bundlePlayRelease
```
The file: `app/build/outputs/bundle/playRelease/app-play-release.aab`. Raise
`versionCode` in `app/build.gradle.kts` for every upload after the first.

### 4. In the Play Console
- **Create the app:** name "שמתי לב", default language Hebrew, app (not
  game), free.
- **Privacy policy:** required (the app reads messages, calls and
  notifications). A draft is in `PRIVACY.md`; host it on a public page and
  give its address.
- **Data safety:** the app collects and shares nothing, since everything is
  processed and kept on the phone. Network use: model downloads, and the
  WhatsApp link (to WhatsApp, for the user). Data can be deleted (Settings →
  delete everything), and is deleted with the app.
- **Permissions declarations:**
  - Foreground service types `dataSync` and `specialUse`: describe them
    (transcribing and summarizing calls and messages, with a progress
    notification) and attach a short video of the app doing it.
  - Nothing to declare for SMS, call log or all-files access: the Play
    version doesn't ask for them.
- **App content:** content rating questionnaire; target audience 18+; no ads.
- **Store listing:** short and full description (Hebrew), icon (512×512),
  feature graphic (1024×500), at least 2 phone screenshots.
- **Testing:** upload the bundle to a closed test, add the testers (by email
  list or Google Group), and keep 12 opted in for 14 days (personal account).
  Then apply for production.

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
