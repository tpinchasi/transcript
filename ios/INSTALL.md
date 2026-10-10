# Call Transcripts on iPhone — install and use

Call Transcripts turns your recorded phone calls into a Hebrew (or English)
transcript that shows who said what, plays the recording next to it, and
writes a short summary of the call. Everything runs on the iPhone itself:
your calls are never uploaded anywhere.

This guide has two parts:

- **[Part 1 — Installing](#part-1--installing)** is done once, by whoever
  has the Mac (it can be you, or a friend who installs it for you).
- **[Part 2 — Using it](#part-2--using-it)** is for the person with the
  iPhone.

> **Good to know:** the app is new. It has been tested in Apple's iPhone
> simulator but not yet on a real iPhone. If something doesn't work, tell
> whoever gave you the app — see [Troubleshooting](#troubleshooting) first.

## What you need

| | |
|---|---|
| **iPhone** | iOS 18.1 or later (that's the version where the iPhone can record calls). For the summaries: iPhone 15 Pro or any iPhone 16 or newer — they need 8 GB of memory. Older iPhones still get transcripts, just no summaries. |
| **Free space on the iPhone** | About 6 GB: 1 GB for the app and 5 GB for the summary model. |
| **A Mac** | Only for installing. With Xcode (free, from the App Store) and about 30 GB free space. |
| **An Apple ID** | Your normal one is fine. See [the 7-day limit](#the-7-day-limit) below. |
| **A USB cable** | To connect the iPhone to the Mac, once per install. |
| **Access to the code** | The code is in a private GitHub repository: ask its owner to give your GitHub account access. |

---

## Part 1 — Installing

This is done on the Mac. The first time takes about an hour, most of it
waiting.

### 1. Prepare the Mac

1. Install **Xcode** from the Mac App Store. Open it once and let it
   finish installing its extra components.
2. Install **Homebrew** (a tool installer for the Mac): follow the
   one-line instruction at <https://brew.sh>.
3. Install **git** if you don't have it, by typing in the Terminal app:
   ```bash
   xcode-select --install
   ```

### 2. Get the code and build everything

Open the **Terminal** app and paste these lines, one at a time. Replace
`yourname` with anything that identifies you — Apple needs each app
identifier to be unique to your Apple ID.

```bash
git clone https://github.com/tpinchasi/transcript.git
cd transcript/ios
BUNDLE_ID=com.yourname.calltranscripts ./setup.sh
```

`setup.sh` downloads the speech engines and the Hebrew speech model, builds
the parts that need building, and creates the Xcode project. It takes
30–60 minutes the first time and prints a ✓ for each finished step. If it
stops with a ✗, the message says what's missing.

### 3. Add your Apple ID to Xcode

In Xcode: **Xcode menu → Settings → Accounts → + → Apple ID**, and sign in.

### 4. Get the iPhone ready

1. Connect the iPhone to the Mac with the cable. On the iPhone, tap
   **Trust** and enter your passcode.
2. Turn on **Developer Mode** on the iPhone: **Settings → Privacy &
   Security → Developer Mode** (it's near the bottom) → turn it on. The
   iPhone restarts; after the restart, confirm **Turn On**.

   If you don't see Developer Mode, do step 5 once first — the option
   appears after Xcode has tried to install an app on the iPhone.

### 5. Install the app

1. In Finder, open the `transcript/ios` folder and double-click
   **CallTranscripts.xcodeproj**. Xcode opens it.
2. In the left sidebar, click **CallTranscripts** (the blue icon at the
   top). In the middle, under **Targets**, select **CallTranscripts**, open
   the **Signing & Capabilities** tab, and under **Team** choose your name
   (it says "Personal Team" for a free Apple ID).
3. Do the same for the second target, **LlamaKit**.
4. At the top of the Xcode window, click the device name and choose your
   iPhone.
5. Press the **▶ Run** button (or ⌘R). The first build takes a few
   minutes; then the app is copied to the iPhone (about 1 GB) and opens.

### 6. Trust the app on the iPhone

The first time, the iPhone says **"Untrusted Developer"**. Go to
**Settings → General → VPN & Device Management**, tap your Apple ID under
"Developer App", and tap **Trust**. Then open Call Transcripts from the
home screen.

### The 7-day limit

With a free Apple ID, Apple lets self-installed apps run for **7 days**.
After that the app stops opening. To renew: connect the iPhone to the Mac,
open the project in Xcode, and press **▶ Run** again (step 5). Your calls,
transcripts and the summary model are kept.

A paid Apple Developer account ($99 a year) extends this to a year, and
also allows installing through TestFlight, without a cable.

### Updating to a new version

On the Mac, in Terminal:

```bash
cd transcript
git pull
cd ios
BUNDLE_ID=com.yourname.calltranscripts ./setup.sh
```

Then press **▶ Run** in Xcode with the iPhone connected. Your calls are kept.

---

## Part 2 — Using it

### First time: download the summary model

1. Open **Call Transcripts** and tap the **gear** (top left).
2. Under **Summaries**, tap **Download summary model (4.9 GB)**. Use Wi-Fi,
   and keep the app open until it finishes (10–30 minutes, depending on
   your connection).
3. Check the other settings:
   - **Language:** Hebrew (the default), English, or Auto-detect.
     Choosing the language gives better results than auto-detect.
   - **Speakers:** how many people are on your calls — **2** for a normal
     phone call. Use Auto for calls with more people, or Off if you don't
     want speaker labels.
4. Tap **Done**.

You can skip the summary model: you'll still get transcripts with speakers,
just without summaries.

### Every call: record it

The iPhone records calls itself (iOS 18.1 and later):

1. During a call, tap the **record button** at the top left of the call
   screen. Both you and the other person hear a short announcement that
   the call is being recorded.
2. To stop, tap the button again, or just hang up.

The recording is saved in the **Notes** app, in the **Call Recordings**
folder.

> If you don't see a record button during calls, call recording isn't
> available on your iOS version or in your region. You can still use the
> app with any other audio recording (see "From Files" below).

### Every call: send it to the app

**From Notes** (the usual way):

1. Open **Notes** → **Call Recordings** → the call.
2. Open the recording's menu (tap the recording, or the **•••** button
   next to it) and tap **Share**.
3. In the share sheet, choose **Call Transcripts**. If you don't see it,
   swipe the row of apps and tap **More**.

**From Files:** in Notes choose **Save Audio to Files** instead, then in
Call Transcripts tap **+** (top right) and pick the file. The **+** button
also works for any other audio recording (voice memos, WhatsApp audio
saved to Files, and so on).

*The exact menu names in Notes can differ slightly between iOS versions.*

### Wait for it to finish

The call appears at the top of the list with a progress bar:
transcribing, then identifying speakers, then summarizing.

- **Keep the app open** until it's done. The screen stays on by itself
  while the app works. If you switch away or lock the phone, iOS may stop
  the work; the call then shows a message, and you tap **Transcribe** on
  its page to start again.
- It takes a few minutes for a typical call. You can import several calls;
  they're done one after another.

### Read and listen

Tap a call in the list:

- **Player** at the top: play, pause, or drag to any point.
- **Summary**: what the call was about, the main points, and next steps.
  It's written by a small model on the phone, so check important details
  (dates, amounts, names) against the transcript. **Summarize again**
  writes a new one.
- **Transcript**: each part of the conversation is labelled with who
  spoke and when. **Tap any line to hear it** — playback jumps there, and
  the line being played is highlighted as the recording plays.
- **Rename speakers**: tap a speaker's name (for example "Speaker 1") and
  type a real name, like "Me" or "Dana". The transcript and future
  summaries use it.
- **Share**: the share button (top right) sends the transcript as text —
  to WhatsApp, Mail, Notes, and so on.

To delete a call, swipe it left in the list.

### Good to know

- **Accuracy.** The Hebrew speech model is very good with clear speech.
  Speaker labels come from the voices alone, so short replies ("yes",
  "ok") are sometimes given to the wrong person. Summaries come from a
  small model and can miss things or get details wrong.
- **Privacy.** Everything — transcripts, speaker labels, summaries —
  happens on the iPhone. The only things the app downloads are its models;
  your recordings and transcripts never leave the phone (unless you share
  them yourself).
- **Recording people.** The iPhone tells the other person the call is being
  recorded. The rules on recording calls differ between countries; it's
  your responsibility to follow them.
- **Battery.** Transcribing and summarizing are heavy work: the phone gets
  warm and uses battery. For long calls, it's best done while charging.

---

## Troubleshooting

| Problem | What to do |
|---|---|
| **The app doesn't open** after a week | The [7-day limit](#the-7-day-limit): reinstall from Xcode (connect, ▶ Run). |
| **"Untrusted Developer"** | Settings → General → VPN & Device Management → your Apple ID → Trust. |
| **Xcode: "Developer Mode disabled"** | On the iPhone: Settings → Privacy & Security → Developer Mode → on. |
| **Xcode: the bundle identifier is not available** | Someone already uses that ID. Run `setup.sh` again with a different `BUNDLE_ID` (step 2). |
| **Xcode: signing fails and mentions "Increased Memory Limit"** | Your Apple ID can't use that option. Run `MEMORY_ENTITLEMENT=0 BUNDLE_ID=com.yourname.calltranscripts ./setup.sh`, then ▶ Run again. Summaries may then fail on some iPhones for lack of memory. |
| **Call Transcripts isn't in the share sheet** | Swipe the row of apps → **More**. Or save the recording to Files and use **+** in the app. |
| **"The app stopped while working on this call"** | The work was interrupted (the app was closed, or the phone locked). Open the call and tap **Transcribe**. |
| **No summary** | Download the summary model in Settings. If it is downloaded: on iPhones with less than 8 GB of memory, summaries can't run. |
| **Summary model download fails** | Check the Wi-Fi and free space (5 GB), then tap Download again. |
| **"No speaker labels"** under the summary | The recording had too little speech to tell voices apart. The transcript is still fine. |
| **Very slow** | Normal for long calls on older iPhones. Keep the app open and the phone charging. |
