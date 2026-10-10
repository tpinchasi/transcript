# Call Transcripts (iPhone)

The iPhone version of the Android app: Hebrew transcripts with speaker
labels and an on-device summary, next to the recording — all on the phone.

**Installing and using it: see [INSTALL.md](INSTALL.md)** (step-by-step, for
non-developers too).

## How it differs from Android

iOS doesn't let apps access phone calls or other apps' files, so there's
no automatic pickup and no transcription during the call. Instead:

1. Record the call with the iPhone's built-in recorder (the record button
   during a call; iOS announces the recording to the other side). It's
   saved in the Notes app.
2. In Notes, open the recording → **Share** → **Call Transcripts**
   (or save it to Files and tap **+** in the app).
3. The app transcribes it, labels speakers and writes a summary. Keep the
   app open meanwhile (the screen stays on while it works).

## Build

Needs a Mac with **Xcode** (App Store) and Homebrew.

```bash
./setup.sh
```

It downloads whisper.cpp and llama.cpp (prebuilt frameworks), builds
sherpa-onnx for iOS (10-20 minutes, once), copies the models into the app,
and generates `CallTranscripts.xcodeproj`. Then open it in Xcode, select
your iPhone, and Run. Signing: add your Apple ID in Xcode → Settings →
Accounts, and pick it as the team. A free Apple ID works, but the app must
be reinstalled from Xcode every 7 days; a paid developer account removes
that.

The summary model (Gemma 4 E4B, 4.9GB) is downloaded in the app's
Settings. It needs a recent iPhone with 8GB of memory (15 Pro or later).

## Code

- `CallTranscripts/Engine/` — the processing, a port of the Android app:
  `Audio` (decode to 16kHz), `Whisper` (whisper.cpp, on the GPU),
  `Diarizer` (sherpa-onnx), `Speakers` (speaker assignment), `Llama` +
  `Summarizer` (Gemma 4 via llama.cpp, same prompts as Android),
  `Pipeline`. Same JSON transcript format as the other apps.
- `CallTranscripts/App/` — SwiftUI app: call list, import, the call page
  (player, summary, transcript), settings.
- `Tools/engine-test.sh` — runs the Engine code on a Mac (macOS builds of
  the same frameworks), to test without an iPhone.
