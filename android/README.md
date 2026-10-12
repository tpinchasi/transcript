# Call Transcripts (Android)

An Android app that transcribes your phone calls **on the phone itself**,
with speaker labels, and plays each recording side by side with its
transcript. Nothing is uploaded anywhere.

It relies on the phone's built-in call recorder (Samsung's Phone app
saves every call to `Recordings/Call/`). The app finds those recordings,
transcribes them, and — if you turn it on — does so automatically after
every call.

Same engine as the desktop app: [whisper.cpp](https://github.com/ggml-org/whisper.cpp)
for speech-to-text and [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)
for "who spoke when", both compiled into the app.

## Install

One-time setup on the Mac (the desktop app's `install.sh` already
installed `whisper-cpp`):

```bash
brew install openjdk@17 && brew install --cask android-commandlinetools
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
sdkmanager --sdk_root=$HOME/Library/Android/sdk \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0" \
  "ndk;27.2.12479018" "cmake;3.22.1"
```

On the phone, enable USB debugging: Settings → About phone → Software
information → tap **Build number** 7 times, then Settings → Developer
options → **USB debugging**. Connect it by USB and accept the prompt.

Then:

```bash
./deploy.sh
```

This makes the Hebrew model once on the Mac (ivrit.ai's large-v3-turbo,
quantized to ~550MB), builds the app with the model built in (~680MB
APK), and installs it. Re-run it after code changes.

**Without USB:** send the APK (`app/build/outputs/apk/release/app-release.apk`)
to the phone any way you like (Quick Share, Google Drive) and open it to
install (allow "Install unknown apps" when asked). It's self-contained.

## Phone settings

The app shows a checklist for what's missing. In short:

- **Auto-record calls** — Phone app → ⋮ → Settings → Record calls →
  Auto record calls. Without this there's nothing to transcribe.
- **Allow** access to audio files and notifications when asked.
- **Battery: Unrestricted** (the app asks). Needed for automatic
  transcription; otherwise you get a "tap to transcribe" notification
  instead.
- Turn on **Transcribe new calls automatically** on the home screen.
  Only calls recorded after you turn it on are picked up; older ones
  have a Transcribe button.
- Or, for only some people: tap ☆ next to a call (or on its page) to add
  that contact to **your contacts**: their calls are always transcribed from
  then on, even with the switch above off, and their WhatsApp messages are
  saved (see below). Your contacts are listed under the switch (× to
  remove). The contact is taken from the recording's file name, so it's
  the name Samsung shows (or the number, for someone not in your
  contacts).
- **Transcribe during calls** (on by default, under it) needs phone-state
  access, which the app asks for.

## Your name instead of "Speaker 1"

In Settings → **Your voice**, enter your name and record ~30 seconds of
your voice. Each call then gets your name and the contact's instead of
"Speaker 1/2": every speaker's voiceprint (sherpa-onnx speaker embedding,
the model speaker identification already uses) is compared with yours
(`Voice.kt`). **Name speakers in earlier calls** does the same for calls
already transcribed. If a call gets it wrong, tap your name in it →
**This is me**: that fixes it and adds your voice as it sounds in calls,
the best reference. Names you set by hand are never replaced. Your voice
is kept on the phone only.

## Transcribing during the call

Samsung's recorder writes the recording into `Recordings/Call/` as the
call goes, adding the MP4 index only at hang-up — so Android's decoders
can't read it until then. The app decodes it anyway, with FFmpeg's AAC
decoder (built in, LGPL; `app/src/main/cpp/CMakeLists.txt`), which finds
each audio frame without the index, and remembers where in the file it
got to, so each look only decodes what's new (`aac_growing.c`).

When a call starts (`CallReceiver`), `LiveSession` finds the recording,
decodes the new audio every 15 seconds and transcribes it about a minute
at a time, cutting at the quietest moment. It uses 4 threads during the
call, to stay cooler. After hang-up only the last stretch is left, plus
speaker identification (which needs the whole call), then the summary.
On a 2:26 test call the transcript was ready 41s after hang-up; longer
calls take about the same, since the work happens during the call.

**Call waiting and hold.** A session lasts until the phone is back to
idle and follows every recording made meanwhile, each separately:

- Call A starts → A is transcribed as it goes.
- You switch to a waiting call B → A stops growing, so everything of A so
  far is transcribed and saved (in the app's cache, `live/`); B is
  transcribed as it goes.
- B ends → B's transcript is finished (rest of the audio, speakers) and
  saved right away; its summary waits for the end of the session.
- Back to A → A continues from where it stopped, as long as the
  recorder carries on in the same file.
- All calls over → A is finished, then the summaries (B's, A's) are
  written.

If the app is stopped mid-call, a later session continues each recording
from its saved progress. A recording that can't be finished live is
picked up after the call, the normal way.

If a phone hides the recording from apps until the call ends, the app
says so and asks for "All files access"; meanwhile the call is picked up
after it ends, the normal way.

## Models

Settings lists the whisper models. The Hebrew one is built into the APK
and streamed from it (not unpacked, so it doesn't take space twice); the
others can be downloaded in the app, and any ggml model file can be added
with **Import a model file…**. Build with `-PbundleModel=none` for a small
APK without the built-in model.

| Model | Size | Notes |
|---|---|---|
| ivrit.ai large-v3-turbo q5_0 | 574MB | Best Hebrew by far (better than desktop `medium`) |
| large-v3-turbo q5_0 | 574MB | Multilingual |
| small q5_1 | 190MB | Much faster, rough Hebrew |

## Summaries

After each call is transcribed, the app writes a short summary — an
overview, up to five main points, next steps — **on the phone**, with
Google's Gemma 4 E4B (a 4.9GB one-time download in Settings → Summaries;
`deploy.sh` copies it over USB if it's on the Mac). It runs through
llama.cpp, in its own module (`llama/`) so its copy of ggml can't clash
with whisper.cpp's.

It was chosen in a bake-off on a real Hebrew call. The 2B-size models
(Gemma 4 E2B, DictaLM 3.0 1.7B, Qwen3 4B) either retold the call line by
line, invented facts, or got them wrong when made to summarize. Gemma E4B
with a summary-style prompt wrote a real summary, mostly accurate (about
7.5/10 against a hand-written reference) — still check important details
against the transcript. Summarizing a normal call in small pieces one after
another was also tested, and was worse.

Long calls that don't fit the model in one go (more than ~20 minutes) are
split into ~7-minute parts at speaker turns; each part becomes a list of
concrete notes, and the notes are compressed into one summary
(`Summarizer.kt`).

**Keeping the model loaded** (Settings → Summaries, default 5 minutes):
after a summary, the model stays in memory, so the next summary (a call or
a chat) skips loading it. While it waits, a notification shows until when,
with **Free now** (`SummaryModel.kt`). It's freed early when memory runs
low and before a call is transcribed during the call. Measured on a Galaxy
S25 Ultra with llama.cpp's `llama-bench`: loading takes 6–8s, then the
model reads ~70 tokens/s and writes ~14 tokens/s. A short WhatsApp summary
(~600 tokens in, ~250 out) takes ~35s, of which loading is ~7s. Loaded, it
holds ~2.9GB of memory plus ~1.5GB of file cache that Android can reclaim.
Loading without llama.cpp's weight repacking takes ~3s, but then reading is
3.7× slower (19 tokens/s), so repacking stays on.

## WhatsApp summaries and tasks

The 💬 button on the home screen opens **WhatsApp summaries**. It uses the
same **your contacts** list as calls: adding someone there (or ☆ on a call)
transcribes their calls and saves their WhatsApp messages. Groups can be
added too. A number that isn't in your contacts matches however it's written
("050-123-4567" in a call, "+972 50-123-4567" in WhatsApp). The app saves
their messages, transcribes
their voice messages, and on **Summarize** writes a summary and a task list
(who has to do what, by when). You tick tasks off as they're done. Everything
stays on the phone, with the same models as for calls.

WhatsApp has no way for other apps to read chats, so the messages come from
WhatsApp's **notifications** (`WhatsAppListener.kt`). That means:

- Only messages that show a notification are saved. Not saved: messages
  that arrive while that chat is open on the phone, muted chats, and replies
  typed in WhatsApp itself (replies sent from the notification are saved).
  Nothing from before you followed the chat is saved.
- Voice messages arrive in the notification as just "🎤 Voice message
  (0:12)". The app finds the audio among the files WhatsApp saves
  (`Android/media/com.whatsapp/…/WhatsApp Voice Notes/`), by when the file
  arrived and its length. This needs **All files access**. Two voice
  messages of the same length arriving at the same moment could be mixed
  up.

Setup, on the WhatsApp screen: allow **notification access**, and **All
files access** for voice messages. If notification access is greyed out
(Android 13+ does this for apps installed from a file rather than over
USB), go to App info → ⋮ → **Allow restricted settings** first. Then add chats
from **Recent**, where names appear as messages arrive, or add one by name
as it appears in your contacts. Battery: Unrestricted lets voice
messages be transcribed a minute after they arrive; otherwise that happens
when you tap Summarize.

**Automatic summaries** (on by default): each new message from a contact
restarts a 5-minute countdown for them (`ChatSummaryJob`, a JobScheduler job
per contact, so it survives the app being closed). When it runs out, the app
summarizes everything since that contact's last summary (the chat's
*watermark*), voice messages included. It waits a little longer if a voice
message's file hasn't arrived yet, and a chat that never goes quiet is
summarized 30 minutes after its first new message anyway. Each burst gets its
own summary; the chat page lists them newest first.

**About each contact**: on a contact's WhatsApp page, **About → Add** takes
three things in your own words: who they are ("my accountant, handles the
business's taxes"), what their summaries should cover ("only money,
documents and deadlines"), and what to remind you about ("payments I have to
make, documents they ask for"). They go into that contact's summary prompt
(`Profiles.kt`, `Summarizer.chatStyle`), so small talk drops out and only
reminders of that kind are made.

**Reminders**: each comes with a due date (and time) when the messages give
one, and the app notifies you then, at 9:00 when there's no hour, with a
**Done** button (`Reminders.kt`). Notifications are exact if the app is
allowed Settings → Apps → Special access → **Alarms & reminders**, else they
may come a few minutes late. Gemma can't work out dates itself: asked to,
it put "by Tuesday", said on a Thursday, on that Saturday. So before the
model sees the messages, the app writes each date word's date next to it,
worked out from that message's day: "עד יום שלישי [2026-10-13]", "מחר",
"today", "Wednesday", and weeks and months: "סוף השבוע הבא" (next week's
Thursday: Hebrew weeks run Sunday to Thursday), "בשבוע הבא", "בעוד שבועיים",
"סוף החודש", "end of next week" (next week's Friday), "next month". Tried on
sample Hebrew chats and calls with llama.cpp on the Mac, the model then
copied the right dates. Two wordings came out of those tries: the reminders
line asks for *all* requests, even small ones (without it, "buy flowers and
wine on the way" was dropped every time), and a voice message is marked
inside the line ("Yossi: [voice message] …"; as "Yossi (voice message):", a
payment asked for in it was skipped every time).

**Calls** get the same: the contact's About text goes into their call
summaries, and a call's "next steps" are reminders, with dates and
notifications. They're kept in the contact's reminders list (marked 📞) and
shown on the call's page, where About can be edited too. Summarizing a call
again replaces the open reminders from that call. Without an About text,
the model sometimes gives a reminder to the wrong person (in a sample call
with a wife, her mother); saying who the contact is fixed that.

**Pictures and documents** (an invitation, a notice, a PDF): with Gemma's
vision part downloaded (Settings → Summaries → "Gemma 4 E4B — pictures",
950MB, from the same Google repository; `deploy.sh` copies it from the Mac),
a picture or PDF in a followed chat is read on the phone, its text copied
word for word (`ImageReader.kt`, llama.cpp's `mtmd` in the `llama` module),
and goes into the summary like a message. The notification says only
"📷 Photo" or "📄 name.pdf"; the file is the one WhatsApp saves
(`WhatsApp Images`, `WhatsApp Documents`): a document by its name, a picture
by when it arrived. That can swap two pictures from different chats that
arrive together, so the chat page shows each picture with what was read.
Documents WhatsApp doesn't download by itself (on mobile data) are read once
you download them in WhatsApp. Tried on a Hebrew wedding invitation with
llama.cpp on the Mac: every date, time, place and phone number came out
right (a few words wrong); asking for a description instead got the weekday
and the street wrong. A picture is ~1,100 tokens to the model.

**Events**: summaries also list events, with their date and time (an
invitation's wedding, a meeting), reminded of that morning at 9:00, or the
evening before at 20:00 when they start before 11:00. They're a section of
their own because mixed in with the reminders, the wedding was left out
(nothing to "do"). A request to whoever reads (an invitation's "please
RSVP") is yours.

**Groups** are followed like contacts: they appear under Recent (👥) after a
message arrives from them. A muted group (or an archived one, with WhatsApp's
"Keep chats archived" on) sends no notifications, so nothing can be saved
from it. To follow one: unmute it in WhatsApp (custom notifications: tone
None, vibrate Off), add it, and turn on **Hide its WhatsApp notifications** on
its page: each message is saved and its notification taken away
(`Settings.quietChats`).

**Summarize** covers the period you pick (new since the last summary, 24
hours, 7 days, all). Tasks build up across summaries: a new summary replaces
only the open tasks from the messages it covers, and the rest stay until
ticked off or removed (`Chats.kt`).

## Speed

Transcription runs on the CPU, using the build of whisper.cpp that matches
the phone's chip (picked automatically at startup).

Threads: one per core in the phone's main group of equally fast cores (6
on a Galaxy S25 Ultra), capped by the cores Android allows the app at
that moment (it takes the fastest two away when the app is off screen).
Measured on the S25 Ultra: sustained work heats the phone within a minute
and the two fastest cores throttle hardest (to ~1GHz); with 8 threads they
held the other six back, and a hot phone was ~2× slower than with 6.
Speaker identification runs after transcription, not alongside it, so
the two don't compete for cores.
The built-in Hebrew model is mixed-precision: 8-bit encoder weights (fast
on chips with int8 matrix instructions) and 5-bit decoder weights — made by
`tools/mix_model.py`, loaded via a small whisper.cpp patch
(`app/src/main/cpp/patches/`). On a Galaxy S25 Ultra, speech-to-text takes
roughly 0.45× the call's length on a cool phone.

The GPU was tried and dropped: on the S25 Ultra's Adreno 830, whisper.cpp's
Vulkan shaders don't compile, and OpenCL (after fixing a crash) was slower
overall than the CPU and made the screen stutter.

Every transcript shows how long each stage took. Settings has knobs:
threads, and fast (greedy) vs. thorough (beam search) decoding.

## How it works

1. `Recordings` finds call recordings via MediaStore; `NewRecordingJob`
   is woken by Android whenever the audio library changes.
2. `TranscribeService` (a foreground service with a wake lock, so it
   survives the screen turning off) runs the `Pipeline`:
   decode to 16kHz mono (`AudioDecoder`) → whisper in 5-minute
   chunks (`WhisperLib`, JNI to `src/main/cpp/whisper_jni.cpp`) → speaker
   diarization (`Diarizer`, sherpa-onnx's C API via
   `src/main/cpp/diarize_jni.cpp`) → speaker assignment (`Speakers.kt`, a
   port of the desktop `diarize.py`).
   The decoded audio goes to a 16-bit file in the app's cache (`PcmFile`,
   ~115MB per hour of call, deleted when done), not into memory: an hour
   and a half as one Java array is more than Android lets an app have.
3. Transcripts are saved as JSON in app storage, in the same format as
   the desktop app's `.json` files.

Build notes: whisper.cpp v1.9.2 is fetched by CMake at build time; the
sherpa-onnx `.aar` and diarization models are downloaded by Gradle on the
first build (`fetchNativeDeps`). whisper.cpp (v1.9.4 here, for its Android
CPU variants) is built with one CPU backend per generation of ARM chip,
loaded at runtime.
