# IFocus — architecture

How the app is put together: every flow from what comes in (a call, a
message, something said) to what comes out (a task, an event, an alarm, a
notification), with the component and the model at each step. As of
0.9.38 (versionCode 47, 4.11.2026). The README tells each feature's story
and why it is the way it is; this file is the map. Kotlin files are in
`app/src/main/java/io/github/tpinchasi/perfectspouse/` unless a path says
otherwise.

**Contents:**
1. [At a glance](#1-at-a-glance)
2. [Models and native engines](#2-models-and-native-engines)
3. [The runtime: services, jobs, receivers](#3-the-runtime-services-jobs-receivers)
4. [A phone call](#4-a-phone-call)
5. [Messages: WhatsApp, SMS, email, shares](#5-messages-whatsapp-sms-email-shares)
6. [The summary: shared by calls and messages](#6-the-summary-shared-by-calls-and-messages)
7. [The voice button](#7-the-voice-button)
8. [Requests said aloud](#8-requests-said-aloud)
9. [After an item exists](#9-after-an-item-exists)
10. [The model's second opinions](#10-the-models-second-opinions)
11. [Storage and retention](#11-storage-and-retention)
12. [The two flavors](#12-the-two-flavors)
13. [Testing on the Mac](#13-testing-on-the-mac)
14. [Known gaps and leftovers](#14-known-gaps-and-leftovers)

## 1. At a glance

```mermaid
flowchart LR
  subgraph IN[What comes in]
    CALL["Phone call recording"]
    WAN["WhatsApp notification"]
    WAL["WhatsApp linked device"]
    SMS["SMS notification"]
    MAIL["Gmail notification"]
    SHARE["Shared into the app"]
    BTN["Voice button"]
    HOME["Said aloud at home"]
  end
  subgraph Engines[On the phone]
    W["Whisper: ivrit.ai Hebrew"]
    D["sherpa-onnx: speakers and voiceprints"]
    Z["Streaming Hebrew Zipformer: name spotting"]
    V["Gemma vision part: pictures, PDFs"]
    G["Gemma 4 E4B: summary, tasks, checks"]
    MW["Word correction: Hebrew word list + Gemma's yes/no"]
  end
  subgraph OUT[What comes out]
    T["Tasks and events, per person"]
    A["Alarms and reminders"]
    N["Notifications"]
    C["Phone calendar"]
    S["Shared group sheets"]
    L["Shopping list and task groups"]
  end
  CALL --> W
  W -->|"calls"| D
  D --> G
  WAN & WAL & SMS & MAIL --> G
  WAN & WAL -->|"voice notes"| W
  W -->|"voice notes"| G
  WAN & WAL & SHARE -->|"pictures, PDFs"| V
  V --> G
  BTN --> W
  W -->|"voice button"| MW
  MW -->|"voice button"| G
  G -->|"tasks from calls, voice notes, pictures"| MW
  MW --> T
  HOME --> Z --> D
  G --> T --> A
  T --> N
  T --> C
  T --> S
  G --> L
```

The ground rules everything follows:
- **Everything runs on the phone.** Nothing is uploaded. The only network
  traffic is downloading the models, WhatsApp itself (as a linked device,
  if the user links it), public Google links read without signing in, and
  Google Sheets the user picked (sign-ups, sharing groups).
- **One worker does the heavy work.** `TranscribeService` runs one job at a
  time from one queue (`Jobs.next`): a live call first, then recordings,
  then chats, then background catch-up. The speech model and the summary
  model are never both busy.
- **The summary model stays loaded** between jobs (`SummaryModel`), and is
  freed when free memory falls under 1.5 GB.
- **Words the speech model got wrong are corrected** (`Misheard`, §4):
  a word the Hebrew word list doesn't know, or that doesn't fit, is
  replaced by a sound-alike that Gemma says fits, before the voice button
  reads what was said, and in tasks that came from a call, a voice note or
  a picture.
- **Hebrew throughout.** Whisper's language is fixed to Hebrew. Gemma may
  write only Hebrew and Latin letters (`nativeSetHebrewOnly`), since it
  slipped Arabic words into Hebrew summaries whatever the prompt said.

## 2. Models and native engines

All downloads go through `Models.kt` with Android's DownloadManager into
the app's external files folder, `models/`. They are Wi-Fi only unless the
user allows mobile data, need 500 MB spare, and are pinned to a revision.
A file is renamed from `.part` only when its size is exact.
`DownloadReceiver` finishes a download with the app closed and starts what
was waiting for it.

| Model | File | Size | Source (pinned) | Used by |
|---|---|---|---|---|
| Speech to text: ivrit.ai's Hebrew Whisper large-v3-turbo, 8-bit encoder, 5-bit decoder | `ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin` | 810 MB | `tpinchasi/ivrit-whisper-large-v3-turbo-ggml-q8enc-q5dec` on Hugging Face. Built into the APK in the full flavor | Calls, voice messages and short videos, the voice button |
| Summary model: Gemma 4 E4B, quantization-aware, Unsloth's Q4_K_XL | `gemma-4-E4B-it-qat-UD-Q4_K_XL.gguf` | 4.2 GB | `unsloth/gemma-4-E4B-it-qat-GGUF` | Summaries, every task check (§10), the voice button, voice requests, reading pictures |
| Gemma's vision part, Q8_0 | `mmproj-gemma-4-E4B-it-Q8_0.gguf` | 560 MB | `ggml-org/gemma-4-E4B-it-GGUF` | Pictures, PDFs, a video's middle frame (`ImageReader`) |
| Hebrew word frequencies | `he_full.txt` → `files/words-20.txt` | 19 MB | `hermitdave/FrequencyWords` on GitHub, CC BY-SA 4.0 | Misheard words (`Words`, `Misheard`): words seen at least 20 times |
| Streaming Hebrew recognizer (Zipformer2, 66M, int8): encoder, decoder, joiner, tokens, BPE | `he-stream-*.onnx`, `he-stream-tokens.txt`, `he-stream-bpe.model` | 73 MB | `ivrit-ai/zipformer2-66m-streaming-he`, CC BY 4.0 | Requests said aloud only. Downloaded only when that's turned on |
| Speaker segmentation: pyannote 3.0 | `assets/diarization/segmentation.onnx` | 6 MB | sherpa-onnx releases, bundled at build time | Speaker labels in calls |
| Speaker embedding: 3D-Speaker ERes2Net (VoxCeleb) | `assets/diarization/embedding.onnx` | 26 MB | sherpa-onnx releases, bundled | Speaker labels, the owner's voice (`MyVoice`), the family's voiceprints (`Voices`) |

Google's own Gemma build (`gemma-4-E4B_q4_0-it.gguf` and its mmproj) is
still used if it's on the phone, until the files above arrive; then it's
deleted (`Models.dropReplaced`).

**Native libraries** (arm64-v8a only, 16 KB pages):

| Library | What's in it | Loaded by |
|---|---|---|
| `libwhisperjni.so` (`../android/app/src/main/cpp`) | whisper.cpp at 4da27c4 (after v1.9.5) with the mixed-weights and NPU patches, ggml with a CPU backend picked at runtime, FFmpeg 7.1.1's AAC decoder (LGPL, reads a half-written recording), the sherpa-onnx C API for speakers, and (0.9.41) `qnn_voice.cpp`, the voiceprints on the NPU | `WhisperLib`, `Diarizer`, `Voice` (`calltranscripts/NativeBindings.kt`) |
| `libsherpa-onnx-c-api-npu.so` (0.9.41) | sherpa-onnx 1.13.8's C API with `patches/sherpa-embedding-hook.patch`: the voiceprints it makes can be handed to the NPU. Built against the AAR's `libonnxruntime.so`; replaces the AAR's `libsherpa-onnx-c-api.so` | `libwhisperjni.so` |
| `libQnnHtp.so`, `libQnnSystem.so`, `libQnnHtpV75/V79/V81Stub.so` and `…Skel.so` (0.9.41) | Qualcomm's QNN runtime 2.42 (Maven Central's `qnn-runtime`), in a Play module per chip (`speakers/`): only phones with that chip get it, with its generation's stub and skel | `qnn_voice.cpp`, loaded by path |
| `libwhisper-npu.so`, `libwhisper-htp-v75/v79/v81.so` | whisper.cpp's ggml Hexagon (NPU) backend, loaded only when it's used; the code that runs on the NPU, one per generation | `WhisperLib.nativeLoadNpu` |
| `libllamajni.so` (`../android/llama`) | llama.cpp b11800 with mtmd (vision), KleidiAI, `armv8.2-a+dotprod+fp16`, and ggml's Hexagon (NPU) backend | `LlamaLib` |
| `libggml-htp-v75/v79/v81.so` | llama.cpp's code that runs on the NPU | the Hexagon backend, through `libcdsprpc.so` on the phone |
| sherpa-onnx 1.13.8 AAR | sherpa-onnx's JNI and `libonnxruntime.so` | `KeywordSpotter`, `OnlineRecognizer` (`Listen.kt`) |
| `libgojni.so` (`whatsapp/`, gomobile) | whatsmeow, the WhatsApp linked-device client | `WhatsAppLink` (Java package `io.github.tpinchasi.wa`) |

**Threads** (`Device.kt`):

| Work | Threads |
|---|---|
| Whisper (`transcriptionThreads`) | ¾ of the cores, or fewer if Android allows fewer; a quarter of the cores in the background or in power saving |
| Whisper during a call (`LiveSession`) | 4, so the phone stays cooler |
| Gemma: summaries, checks, pictures, voice requests (`summaryThreads`) | Half the cores |
| Gemma: the voice button (`voiceThreads`) | The fast cores only (at least 70% of the fastest core's speed): 8 on the S25 Ultra, 6 of 10 on the S24 |
| Speaker labels | min(4, allowed cores); on the NPU (0.9.41) the voiceprints don't need them, the segmentation still does |
| Voiceprints | 2 |
| The streaming recognizer | 1 |

**Memory:** on phones under 9 GB, Gemma copies up to 28 of its 42 layers
into fast memory, depending on what's free. Opening Whisper frees an idle
Gemma when memory is tight (`Pipeline.openWhisper`). Gemma's short
contexts (2048 tokens) are kept between calls, so a run of questions
about the same text re-reads only the part that differs
(`LlamaLib.nativeKeepContext`). The 8192-token summary context isn't kept.

**The NPU** (`Npu.kt`): on a Snapdragon 8 Gen 3, 8 Elite or 8 Elite Gen 5,
Gemma loads on the Hexagon NPU, with all its layers, or on a phone under
9 GB as many as it would copy. Its vision part goes there too. Whisper's
encoder goes there as well; its decoder stays on the CPU, because one
token at a time is faster there. The NPU runs in its "balanced" power mode.

| On the S25 Ultra (4.11.2026) | CPU | NPU |
|---|---|---|
| A yes/no check (§10) | 2.2 s | 0.3 s, same answers |
| Reading a 5,632-token summary pass | 183 s | 8 s |
| A picture | 101 s | 24 s |
| A 4:40 call | 152 s | 48 s, same words (FLEURS Hebrew: 23.1% / 22.9% WER) |
| Battery: 92 checks / a summary | 719 J / 179 J | 276 J / 33 J |

It's used when "מתקדם → מעבד הבינה המלאכותית (NPU)" is on (the default),
the chip is one of those, and the phone lets the app reach it. It isn't
used once it has failed in this version: a load on it that gives nothing
(then the CPU, at once), the app dying during a step on it three times in
a row with none going through between (`Npu.guarded`; from the second, the
job is done again on the CPU), or three steps that failed on it however
often they were tried. Since 0.9.47 a step the NPU can't take doesn't stop
the app: ggml's Hexagon backend throws ("ggml-hex: fastrpc_mmap failed"),
the JNI bridges pass it on as `EngineFailure` (each turn's context freed
first), and the model is loaded afresh and the step tried again on the NPU
up to twice, then on the CPU (`Summarizer.step`, `ImageReader.ask`,
`Pipeline.transcribePiece` with `Models.reopenWhisper`). Android stopping
the app for memory during a step isn't counted against the NPU: its exit
record (`ApplicationExitInfo`) is read when the app comes back. The parts that need Qualcomm's Hexagon SDK, which
runs only on Linux, are built in Docker by `../android/npu/build-kit.sh`
into `~/.cache/npu-kit`. These are the NPU-side libraries, an interface
stub and the SDK headers. Gradle builds the rest, and a release won't
build without the kit.

**The speakers' voiceprints on the NPU (0.9.41).** Diarization makes a
voiceprint for each speaker in each 10-second window, one second apart:
~600 for a 5½-minute call, ~200 ms each on four CPU cores. On the NPU each
takes 7 ms, with the same voiceprint (cosine 0.9998). This goes through
Qualcomm's QNN runtime directly (`qnn_voice.cpp`), not ggml:

- **The model, prepared ahead of time per chip** by Qualcomm's desktop
  tools (QAIRT 2.42, Linux only, in Docker: `../android/npu/build-speakers.sh`),
  so the phone needs no compiler (84 MB). A phone can only prepare for its
  own chip. One shape only: 1000 frames, 10 seconds. Shorter speech is
  repeated to fill them, which keeps its voiceprint within 1–2% from 1.5 s
  of speech. The NPU's whole memory is asked for (`vtcm_mb` 0): without it,
  11 ms instead of 7.
- **sherpa-onnx hands them over.** Its diarization is unchanged, except for
  a hook that sends each voiceprint's features to the NPU
  (`SherpaOnnxSetSpeakerEmbeddingHook`, set only during
  `Diarizer.nativeDiarizeOnNpu`). More than 10 seconds, or a failed run,
  goes to the CPU as before.
- **Delivered per chip by Google Play.** A Play module per chip
  (`:speakers_sm8650/8750/8850`, configured in the root `build.gradle.kts`)
  holds that chip's QNN runtime and model. It's installed with the app only
  on phones with that chip (`app/device_targeting_config.xml`, by
  `Build.SOC_MODEL`). That's 18.8 MB more for them (78.6 MB in all for an
  S25), and nothing for others, whose download is 0.5 MB smaller since the
  patched C API is smaller than the AAR's. Its native libraries land in
  the app's own folder, where `ADSP_LIBRARY_PATH` points. Downloading
  Qualcomm's files from elsewhere isn't allowed: Play allows native code
  only from Play, and Qualcomm's license allows it only inside the app.
- **On the S25 Ultra** (5.11.2026), three of its recent calls, sherpa's own
  library against the NPU:

  | Call | Same speaker | Speakers step, CPU → NPU |
  |---|---|---|
  | 1:20 | 100% of the time | 20.9 s → 6.4 s |
  | 5:32 | 99.4% | 106.9 s → 24.1 s |
  | 1:16 | 100% | 21.8 s → 6.5 s |

  The rest is sherpa's segmentation, still on the CPU.
- **If it fails.** As the other engines (`Npu.Engine.SPEAKERS`): if QNN
  doesn't open, the reason goes to the trail and the CPU is used from then
  on, in this version. If the app dies during it, the call is done again
  on the CPU. No module (another chip, an APK from elsewhere): the CPU,
  silently. The 8 Gen 3's model runs on the S25 as well (8 ms); the 8 Elite
  Gen 5's is refused there cleanly, and is untried on its chip.

## 3. The runtime: services, jobs, receivers

| Component | Kind | Does |
|---|---|---|
| `TranscribeService` | Foreground service, `specialUse` (API 34+; `dataSync` before) | The one worker: calls, chats, catch-up. One thread, a partial wake lock (up to 6 h), one queue |
| `ListenService` | Foreground service, `microphone` | Requests said aloud (§8). Starts only from the app on screen |
| `MessageListener` | Notification listener | WhatsApp, SMS and Gmail notifications; which call is with whom |
| `CallReceiver` | `PHONE_STATE` receiver | A call began or ended |
| `NewRecordingJob` | Job 1: a new audio file (MediaStore trigger, 3–30 s). Job 3: 20–60 s after a call | Finds recordings to transcribe |
| `WhatsAppJob` | Job 2, every 15 min, with network | Keeps the linked device caught up |
| `WholeCallsJob` | Job 4, while charging | The rest of calls that were cut short |
| `SharingJob` | Job 5, every 15 min, with network | Syncs the sharing groups' sheets |
| `ChatSummaryJob` | Job 100000+hash per chat | Summarizes a chat once it goes quiet (§5) |
| `ReminderReceiver` | Alarms and notification actions | A reminder rings, done, snooze |
| `DownloadReceiver` | `DOWNLOAD_COMPLETE` | Finishes a model download, starts what waited |
| `BootReceiver` | Boot, app updated, exact-alarm permission changed | Re-arms the jobs and alarms, restarts the linked device and downloads, asks to reopen the app if listening was on |
| `BlockSender`, `SharingReceiver`, `VoiceReminderWidget` | Notification actions, the home-screen widget | — |

There is no WorkManager.

**Queue and heat** (`Jobs.kt`, `TranscribeService`): a live call jumps the
queue. Background work pauses 60 s between pieces (not with Whisper on the NPU,
0.9.43) and waits while the phone
is hot (from a 41°C battery or Android's "moderate" level, until 39.5°C,
at most 20 min; 0.9.42, was 39°C and "light"), saying only "ממשיכים בעוד…", not why (0.9.40). An automatic job gives
up after 2 crashed attempts. When Android
blocks a background start, the app posts "tap to transcribe/summarize"
instead.

**Notification channels:**

| Id | Name | Importance | For |
|---|---|---|---|
| `done` | משימות ואירועים חדשים | Default | New tasks and events from a call or chat; a request said aloud |
| `reminders` | תזכורות | High | Reminders and heads-ups |
| `health` | הרשאות והגדרות חסרות | Default | Something missing; listening stopped |
| `listen` | האזנה לבקשות בקול | Low | The listening service's standing notice |
| `background` | עבודה ברקע | Min | The worker's own notice |

**Health checks** (`Health.kt`): notification access, recordings, the call
start, WhatsApp, files, battery, exact alarms, Samsung's auto-record
switch, SMS (full flavor only), the WhatsApp link. A banner's "later"
hides it for a week (a day for auto-record). A background problem is
notified at most once a day.

## 4. A phone call

```mermaid
flowchart TD
  A["CallReceiver: PHONE_STATE"] -->|"off hook, Samsung"| L["LiveSession: transcribe while it goes on"]
  A -->|"idle"| J["NewRecordingJob.afterCall"]
  M["MediaStore: new audio file"] --> J
  SH["Shared recording"] --> J
  J --> R["Recordings.list + CallName.parse: who and when"]
  R --> Q["TranscribeService queue"]
  L --> P
  Q --> P["Decode, 16 kHz mono: AudioDecoder, PcmFile"]
  P --> WH["Whisper, Hebrew, 300 s pieces"]
  WH --> DI["Speaker labels: pyannote + ERes2Net, 2 speakers"]
  DI --> MV["MyVoice: which one is the owner"]
  MV --> SU["Summary: Gemma, section 6"]
  SU --> MH["Misheard words"]
  MH --> CT["CallTasks: whose, and when"]
  CT --> CH["Cancellations and changes"]
  CH --> LS["Task groups, shopping list"]
  LS --> DD["Dedup: one event, not three"]
  DD --> SV["Store.save + Chats.saveCallReminders"]
  SV --> RM["Reminders.sync: alarms, calendar, sharing"]
  RM --> NT["notifyNew: only if a task or event of the owner's was made"]
```

| Step | Component | Model or rule | Numbers |
|---|---|---|---|
| Notice the call | `CallReceiver`, `PhoneCalls` (kept 30 days, at most 200) | `TelecomManager.isInManagedCall` leaves out WhatsApp calls. `PhoneCalls.saw` (from call notifications) says who it's with when the file name doesn't | — |
| Which recorder | `Recorders.kt` | Samsung: read live. Other makers: after the call. Google's Phone app: shared by hand | — |
| Find the recording | `Recordings.list`, `CallName.parse`, `SharedCalls` | MediaStore audio in call-recording folders; each maker's file-name format | Job 1: 3–30 s after the file appears |
| Live, during the call (Samsung) | `LiveSession` | FFmpeg's AAC decoder reads the growing file. Whisper every ~60 s, cut at the quietest 100 ms | Looks every 3 s, then 15 s. After hang-up, waits for the file to settle (5 s, up to 60 s) and for MediaStore |
| How much | `Settings.callMinutes`, `Pipeline.cutPoint`, `CutCalls` | The first 5 minutes by default, cut at a pause. The rest on request, or while charging (`WholeCallsJob`) | Offered for 48 h |
| Speech to text | `Pipeline.run`, `WhisperLib` | ivrit.ai Whisper, Hebrew, greedy, token timestamps, entropy threshold 2.4 | 300 s pieces |
| Speakers | `Diarization`, `Speakers.assignSpeakers` | pyannote segmentation 3.0 + ERes2Net embeddings: split finely (threshold 0.7), then the groups joined by one voiceprint each from up to 30 s of their speech, down to 2 speakers or until the closest two are under 0.6 alike (0.9.44; asked for 2 clusters, sherpa put both people in one on some calls); the embeddings on the NPU where it can (0.9.41, §2). Runs after Whisper, not alongside | Turns of at least 3 words / 1.5 s |
| The owner's voice | `MyVoice.label` | ERes2Net voiceprint against `files/voice.json` | Similarity ≥ 0.35, margin ≥ 0.10; up to 90 s per speaker |
| Summary | `Summarizer`, §6 | Gemma 4 E4B | 8192 context |
| Misheard words | `Misheard`, `Words` | Words seen fewer than 20 times are suspects; candidates are one-letter edits and the model's spelling, scored by P("כן") | Fix at ≥ 70 and 5 above the original; leave out under 50 |
| Whose, real, and when | `CallTasks.check` | §10. The owner's tasks and every event asked whether they're real (`real`, 0.9.39). A day kept only if a sentence it came from says one (`saysWhen`), or it's an event's day | — |
| One event, not three | `Dedup.run/apply` | §10 | Up to 6 days, 4 pairs |
| Save and remind | `Store.save`, `Chats.saveCallReminders`, `Reminders.sync` | §9 | — |
| Notify | `TranscribeService.notifyNew` | Only when something of the owner's was made; "להזכיר לי" and up to 2 "לשתף עם" | Channel `done` |

A recording that came before the speech model waits (`NewRecordingJob`
runs again when it lands). A summary that came before Gemma waits in
`Backlog`.

## 5. Messages: WhatsApp, SMS, email, shares

```mermaid
flowchart TD
  WN["WhatsApp notification"] --> ML["MessageListener"]
  SN["SMS notification"] --> ML
  GN["Gmail notification"] --> ML
  WL["WhatsApp linked device: whatsmeow in Go"] --> WA["WhatsAppLink.received"]
  IM["Export, import, shared file, catch-up"] --> CU["ChatImport, SharedFiles, CatchUp"]
  ML --> CA["Chats.add: filesDir/chats/name.json"]
  WA --> CA
  CU --> CA
  CA --> CJ["ChatSummaryJob: once the chat goes quiet"]
  CJ --> MD["Media: voice notes, pictures, documents, links"]
  MD --> SU["Summary: Gemma, section 6"]
  SU --> CK["Family, ServiceTasks, Misheard, changes"]
  CK --> SH["Shopping and task groups"]
  SH --> SR["Chats.withSources"]
  SR --> MT["MessageTasks: whose, and when"]
  MT --> DD["Dedup"]
  DD --> SS["Chats.saveSummary + Reminders.sync"]
  SS --> SA["Sharing.assign: suggestions only"]
  SA --> NT["notifyNew or the service's notification"]
```

**Ways in:**

| Source | Component | How |
|---|---|---|
| WhatsApp, from notifications | `MessageListener.handle` | Reads the MessagingStyle messages; de-duplicates on time, sender and text (each notification repeats the unread ones). A followed person or group by name, or by the last 9 phone digits. 🎤/📷/📄/🎥 become placeholders for media matched later |
| WhatsApp, as a linked device | `WhatsAppLink.kt` + `whatsapp/*.go` | whatsmeow, linked by pairing code as "Chrome (Linux)". **It never sends anything**: no messages, receipts or presence. Edits, reactions, status and channels are dropped. Media is downloaded on demand. Kept alive by `WhatsAppJob`; if unlinked, falls back to notifications |
| SMS | `MessageListener.handleSms`, `Sms.kt` | A followed person: everything. A service: only if it looks worth reading (`Sms.worthReading`: an appointment, payment or delivery cue with a date, time or cancellation; no one-time codes or ads) |
| Email | `Mail.kt` | **No Gmail API and no Google scope**: only Gmail's notifications (sender, subject, first lines), filtered like a service's SMS |
| Before the app | `CatchUp.kt`, `SmsInbox` (full flavor), whatsmeow's history | Today, a week or a month, only spans no summary covers |
| A WhatsApp export | `ChatImport.kt`, `WhatsAppExport.kt` | A shared .txt or .zip, parsed by date format |
| Shared into the app | `SharedFiles.kt`, `ui/SharedFileSheet.kt` | A picture, PDF, Office file or text, saved in the chosen person's chat as theirs |

**When a chat is summarized** (`ChatSummaryJob`): each new message
replaces the chat's job, so it runs once the chat is quiet: a minute for a
person or a group (0.9.39), 60 s for a service, and at most 3 hours after
the first unsummarized message. What came before is read with it: a
summary of the last 30 minutes is written again whole with the new
messages (`Chats.rolling`), or else the last 12 messages of 3 hours are
context (`Chats.earlier`); `Chats.notFromEarlier` leaves out what only the
earlier ones are behind.

**Media first** (`TranscribeService.chat`): files are matched to their
messages (a file from 2 min before to 6 h after, a voice note's length
within 1 s). If one is still missing after 15 min, the summary waits
another minute.

| Media | Read by | Limits |
|---|---|---|
| Voice notes, videos up to 10 s | Whisper | — |
| Pictures, PDFs, a longer video's middle frame | `ImageReader`: Gemma + its vision part, "copy all the text word for word" | 1600 px, 3 PDF pages, 700 tokens out |
| Word, Excel, PowerPoint, text, CSV | `Documents.read`: the files' XML, tables as rows | 30,000 characters (4,000 in the summary) |
| Public Google Docs, Sheets, Slides, Drive files | `Links.open`: the public export URL, no sign-in | 20 MB. Can be turned off (`Settings.openLinks`) |

**After the summary**, in code order (`TranscribeService.summarizeChat`):
1. `Family.ask`: in a group about a family member, the user's tasks for
   them, asked about the messages naming them.
2. `withoutSent`: what the user sent isn't the user's task.
3. `ServiceTasks.check`: a service's tasks, each asked again (§10).
4. `Misheard.items`: if any text came from a voice note or a picture.
5. Cancellations and changes (`parseChanges`, `applyChanges`): only if the
   messages say so, in a word or asked (`SavedChanges.backed`); an earlier
   item listed again at a time the new messages say is moved
   (`SavedChanges.relisted`).
6. `Shopping.fromSentences`: one-to-one chats marked for shopping, messages
   from the last 2 days (§10).
7. `Lists.fromTasks`, then `Shopping.fromTasks`: tasks that belong on one
   of the user's task groups, or on the shopping list, go there instead.
8. `Chats.withSources`: each task's source messages (up to 3, by shared
   word stems).
9. `MessageTasks.check`: whose (in a group, and since 0.9.35 one-to-one);
   with one person, whether a task of the user's from their messages alone
   is to do at all, not only to answer (0.9.36); in a group, whether it's on
   each member or asked of the user (0.9.39); an event, whether the user or
   theirs take part (0.9.39); and a day kept only if a source message says
   one (§10).
10. `Dedup.run/apply`.
11. `Chats.saveSummary`: personal notes for one-to-one chats only; an
    event's reminder; `Reminders.sync`.
12. `Sharing.assign`: which sharing group's rules each item fits. Only a
    suggestion; nothing is shared until the user taps.
13. Notify: a service gets its own notification with "להפסיק לנטר";
    otherwise `notifyNew`, only when something was made. With nothing made,
    a sign-up sheet can still be offered once.

## 6. The summary: shared by calls and messages

`Summarizer.kt` on `SummaryModel` (`LlamaLib`):

| Setting | Value |
|---|---|
| Context | 8192 tokens |
| Output | up to 1100 tokens |
| Sampling | temperature 0.2, top-k 40, top-p 0.95 |
| Letters | Hebrew and Latin only (`nativeSetHebrewOnly`) |
| Passes | One pass up to 5500 tokens; longer input in ~3000-token parts, then combined |

**The input** (`Chats.summaryInput`, and the call's header):
- the contact, the date, the length (and if only the start was
  transcribed), "אני is <the owner>", what the user wrote about the person
  (`ContactProfile.about`), the family
- up to 15 open items, numbered, so the model can cancel or move them
- one line per message or speaker turn, with the real date in brackets
  after words like "מחר" (`Chats.annotateDates`)

**The sections it writes:**
- בקצרה
- עיקרי הדברים
- אירועים
- תזכורות: `- מי: מה | מועד | למה | חוזר`
- לזכור: personal notes
- ביטולים ושינויים, only when there are open items

**Rules by kind of chat:**
- **Every chat:** what the user sent isn't the user's task.
- **A group:** a request to the whole group is everyone's.
- **A service:** only what the message asks of the user.

**Parsing:** `Chats.parseTasks` turns the reply into `ParsedTask`s (who,
what, due, timed, event, repeat, why, a second date). A day with no hour
gets 09:00; 00:00 is dropped. A list's number ("1.", "2)") is removed,
but not a date opening the line ("03.11.2026"), which is the when, not
who; a line with no words is no task. `parseNotes` and `parseChanges` read the
other sections. `Chats.settle` picks between two dates the model left
(a weekday said on that very day may mean today or next week).

## 7. The voice button

```mermaid
flowchart LR
  B["Voice button or widget"] --> MIC["Mic.record: 16 kHz, Bluetooth mic if there"]
  MIC --> EOS["EndOfSpeech: 1.5 s of quiet"]
  EOS --> WH["Whisper"]
  WH --> MH["Misheard.heard"]
  MH --> U["Gemma: סוג, מה, מתי, מי"]
  U --> P["VoiceReminder.parse"]
  P --> SV["Saved: the person's page, or התזכורות שלי"]
  SV --> RM["Reminders.sync"]
```

- **Recording** (`Mic.kt`): `VOICE_RECOGNITION` at 16 kHz, exclusive audio
  focus, up to 30 s. It stops after 1.5 s of quiet that follows at least
  400 ms of speech, or on "סיימתי". `Mic.busy` pauses the listening
  service meanwhile.
- **Speech to text:** Whisper, on only as much audio as was recorded.
- **Repair:** `Misheard.heard`, as for calls.
- **Reading it** (`VoiceReminder.understand`): Gemma writes four lines:
  סוג (task or event), מה, מתי, מי.
  - The people it may name come from `people()`.
  - Relative dates are annotated (`annotate`).
  - 2048-token context, 160 tokens out, on the fast cores.
  - What's said to go on a list goes there (`listItems`).
- **Parsing** (`VoiceReminder.parse`):
  - copes with lines missing their headings
  - picks between two dates, and reads repeats ("כל יום שלישי")
  - "this morning", once past, becomes the evening
  - a time within 2 minutes of now is dropped unless "עכשיו" or "בעוד" was said
- **Saving** (`VoiceReminder.save`): on the person named, or in
  "התזכורות שלי" (`Reminders.SELF`).
  - A task is saved at once; an event without a date asks when.
  - "לבטל" undoes it.

## 8. Requests said aloud

```mermaid
flowchart LR
  M["Microphone, always on"] --> GT["Sound gate: RMS 300"]
  GT --> KS["Keyword spotter: greeting + owner's name"]
  GT --> RC["Streaming recognizer: the sentence"]
  KS --> AD{"Spotted, or the name opens a clause?"}
  RC --> AD
  AD -->|"yes"| VP["Voices.whose: ERes2Net voiceprint"]
  VP -->|"a chosen voice"| Y["Gemma: a request? P כן ≥ 0.5"]
  VP -->|"no one chosen"| X["Dropped: the trail notes only that"]
  Y -->|"yes"| WT["Gemma: מה, מתי"]
  WT --> TK["Chats.addVoiceTask on the asker's page + notification"]
  Y -->|"no"| X2["Dropped: the trail notes its length, voice and score"]
```

| Stage | Component | Model or rule | Numbers |
|---|---|---|---|
| Service | `ListenService` | Foreground, `microphone`. Starts only with the app on screen; after a reboot or update, a notification asks to open it | — |
| Microphone | `AudioRecord`, `VOICE_RECOGNITION` | 16 kHz, 80 ms frames | — |
| Sound gate | `ListenService.listen` | The model runs only while there's sound | RMS 300; 2.56 s replayed on opening; open 2 s after the sound stops; 25 s ring in memory; sentences up to 20 s |
| Name spotting | `Listen.Hearing`: sherpa-onnx `KeywordSpotter` | Streaming Zipformer; keywords היי/הי/שלום/אהלן + the owner's first name, as the model's word pieces (`Listen.Pieces` reads `bpe.model`) | Threshold 0.25, score 1.0 |
| The sentence | `Listen.Hearing`: `OnlineRecognizer` on the same frames | Modified beam search; ends after 0.8 s quiet, or at 20 s. 20 frames of silence finish it when the gate closes | — |
| Addressed? | `Listen.addressed` | The name, or "ו"+name, within the first 3 words of a clause | — |
| Whose voice | `Voices.whose`, `MyVoice.voiceprint` | ERes2Net voiceprint against each chosen person's | Similarity ≥ 0.40; 0.05 above the next person and the owner |
| A request? | `VoiceRequests.understand` | Gemma, yes/no | P("כן") ≥ 0.5 |
| What and when | `VoiceRequests.understand` | Gemma, the voice button's מה/מתי lines and parser. A day kept only if one was said (`CallTasks.saysWhen`) | 80 tokens, temperature 0 |
| The task | `VoiceRequests.handle` → `Chats.addVoiceTask` | On the asker's page, source `voice`, the sentence kept with it; `ListenService.notifyTask` | One sentence at a time, 2 waiting at most |

- **When it pauses** (the microphone is released): no permission, no name
  set, the model still downloading, no one enrolled, outside the hours
  chosen, during a call, while the app records the user itself.
- **Enrolling** (`ui/VoiceRequests.kt`): five tries of "היי <name>", each
  checked as the app will hear it at home (`Listen.check`), then one
  sentence. One voiceprint per person, in `files/voices/`.

## 9. After an item exists

- **Alarms** (`Reminders.sync`):
  - exact alarms where the user allowed them (`setExactAndAllowWhileIdle`)
  - only the owner's tasks (`Reminders.isMine`) and events ring
  - an event's reminder is 09:00 that day, or 20:00 the evening before if
    it starts before 11:00
  - heads-up 60 min before an event, and 15 min before a task with a time
    said
  - snooze is 1 h
- **The phone's calendar** (`CalendarSync`): `CalendarContract`, into the
  calendar chosen per person. No Google sign-in. Entries follow later
  changes to their event.
- **Sharing groups** (`Sharing.kt`, `SharedSheets.kt`): up to 4 groups.
  - Each is an "IFocus · <name>" Google Sheet in its creator's Drive, with
    `drive.file` access only.
  - Three-way sync every 15 min (`SharingJob`).
  - Items are offered by the group's rules (§10) and shared only when the
    user approves.
- **Sign-up sheets** (`Links.offered`, `SignUps`, `GoogleSheets`,
  `GoogleAccess`):
  - a linked sheet with free rows is offered for 90 days
  - signing up uses Google's Picker with `drive.file` and the Sheets v4
    API: read the cell, write it only if it's empty, read it back
  - sheets are re-read an hour after a summary, and daily
- **The shopping list and task groups** (`Shopping`, `Lists`): stored in
  `files/shopping.json` and `files/lists.json`.
- **Where items show:**

  | Screen | Shows |
  |---|---|
  | בית | Today's and late tasks; today's events |
  | משימות | Every open task of the owner's, with a day ("עם מועד", by day) and without |
  | אירועים | Events to come, by day |
  | A person's page | All of their items, the owner's first; others' behind "גם משימות של אחרים" |

## 10. The model's second opinions

The summary gets some things wrong in the same way every run. Rather
than reword its prompt, each of these is asked again, on its own, about
the sentence or message it came from. Each one was measured on the Mac's
Gemma (§13).

| Check | Asks | Answer used | Where |
|---|---|---|---|
| Misheard words | Does this word fit? Which spelling fits? | P("כן") ×100: fix at ≥ 70 | Calls, voice notes, pictures, the voice button |
| `CallTasks.doer` | The other side said it: theirs, or the owner's? | The words of the answer | Calls |
| `MessageTasks.doer` | In a group: the owner's, the writer's, or everyone's? | The words of the answer | Groups |
| `MessageTasks.doerWith` | One-to-one, made the writer's: do they ask the owner to do it? | P("כן") ≥ 0.8 | One-to-one chats |
| `MessageTasks.toDo` | One-to-one, the user's from the other's messages alone: something to do, not only to answer? | P("כן") < 0.5: left out | One-to-one chats |
| `MessageTasks.toDoInGroup` | A group's, everyone's or the user's: on each member? Named: asked of the user? | P("כן") < 0.35 / 0.5: left out | Groups |
| `MessageTasks.attended` | An event: the user's, their household's or the group's, not one told of? | P("כן") < 0.4: left out | Chats (not services) |
| `CallTasks.real` | The owner's task: asked, or promised? An event: theirs or their family's, to come? | P("כן") < 0.5 / 0.35: left out | Calls |
| `SavedChanges.backed` | A cancellation without a cancel word: cancelled, or no longer needed? | P("כן") ≥ 0.5 | Calls and chats |
| `ServiceTasks.check` | Does the message ask it of the user (or is it needed for its event), so something goes wrong if it isn't done? | "1: כן / 1: לא" per task | Services |
| `Family.ask` | The user's tasks for a family member, in a group about them | Tasks | Groups about family |
| `Dedup` | Which events on this day are the same one? | Groups of numbers, temperature 0 | Calls and chats |
| `Shopping.fromSentences` | Does this message add to the open shopping list? Then what? | P("כן") ≥ 0.5 | One-to-one chats marked for shopping |
| `Lists.fromTasks` | Which of the user's task groups does this go on? | A list's name | Calls and chats |
| `Sharing.assign` | Does this item fit the group's rules? | Yes/no, temperature 0, 10 items at a time | Calls and chats |
| `VoiceRequests` | Is this sentence a request? | P("כן") ≥ 0.5 | Requests said aloud |

P("כן") is the probability that the answer's first token is "כן", read
from the model in one step (`LlamaLib.nativeFirstTokenProbability`).

### Agents with tools (beta, 0.9.45)

Settings → מתקדם → "סוכנים עם כלים (בטא)" (`Settings.agents`, `AgentsMode`):
off by default; למדוד runs them beside today's code, which still saves;
פעיל runs them instead, with today's code when they fail. The design and
its decisions are in the A2A design page (5.11.2026): A2A's objects
in-process, both agents measured against today's code, proposals saved
after today's checks.

| Piece | File | What |
|---|---|---|
| A2A objects | `agents/A2a.kt` | AgentCard, Budget, A2aTask (states), Part, Artifact: in-process, no network |
| Tools | `agents/Tools.kt` | A tool's JSON schema, its validation, the Kotlin that runs it; READ or PROPOSE (nothing a model calls saves) |
| Runtime | `agents/AgentRuntime.kt` | Turn, check each call against its schema, run it, add the results, again; over budget or two bad turns: failed |
| Gemma with tools | `LlamaLib.nativeChatTools`, `cpp/chat_tools.cpp` | One turn in the OpenAI chat format through Gemma 4's own tool tokens; the tool-call grammar once a call starts; the context kept between an agent's turns, so the next reads only the tools' results |
| Planner | `agents/Planner.kt` | A chat's summary: today's prompt plus "the items through the tools first, then the rest"; propose_event, propose_task, propose_change |
| Assistant | `agents/Assistant.kt` | A request said at home (propose_task, then VoiceRequests' yes/no), search (search, again in other words if nothing came back), help (get_help) |
| Where they take over | `agents/Agents.kt` | Off / measure / on for each; the trail's "agents (…)" lines |

The Planner's proposals are written as today's reply's lines
(`Planner.reply`), so `Chats.parseTasks` and everything after it — the
checks above, Misheard, Lists, Shopping, Dedup — run unchanged: the Checker
is today's code, and the two ways compare item for item. Only Hebrew chats
that fit one pass go to the Planner; longer ones go today's way, in parts.
Gemma calls the tools only when told to call them first and write after
their results; told to write first, it wrote the items as text. A section of
items it writes anyway is left out of the reply (and said in the trail).

In למדוד, each chat, request, search and help question writes a trail line
with both ways' time and what each found: "agents (חיים שלי), measured:
today 41s, 1 event(s), 2 task(s); the agent 37s in 2 turn(s), …", then the
items in both, only in today's, only in the agent's.

## 11. Storage and retention

**In the app's private files:**

| Path | Holds |
|---|---|
| `transcripts/<recording>.json` (+ `.error`, `.summary-error`, `.attempts`, `.forgotten`) | Each call's transcript and summary (`Store.kt`, written atomically) |
| `chats/<name>.json`, `chats/voice/`, `chats/media/` | Each person's, group's or service's messages, summaries, tasks, events and notes (`Chats.kt`) |
| `calls/` | Recordings shared into the app |
| `voice.json` | The owner's name and voiceprint |
| `voices/*.json` | The voiceprints of those who may ask aloud |
| `shopping.json`, `lists.json` | The shopping list and task groups |
| `whatsapp/` | The linked device's session (whatsmeow's SQLite) |
| `diarization/`, `words-20.txt`, `listen-keywords.txt` | Model files copied out of the APK, the filtered word list, the spotter's keywords |

**Elsewhere:**
- `cache/`: audio being transcribed, the live call's progress (`live/`),
  imports.
- External files (readable over USB, not by other apps): `models/`, and
  `trail/yyyy-MM-dd.txt`, the app's own log of what it decided (`Trail.kt`).
- Shared preferences: `settings` (`Settings.kt`), `profiles`, `family`,
  `sharing`, `calendar`, `google`, `downloads`, `jobs`, `backlog`, `health`,
  `phoneCalls`, `cutCalls` and WhatsApp's.

**Retention** (`People.pruneHistory`, at most every 6 hours):
- **Messages:** kept 7 days once a summary covers them. Unsummarized ones
  get another 7 days.
- **Transcripts:** a summarized call's transcript goes after 7 days.
- **Summaries and done tasks:** old ones go too. Open tasks and notes stay.
- **The trail:** kept 14 days. It holds no one's words but what's in a
  task:
  - a sentence said aloud that wasn't a request leaves its length, voice
    and score
  - a shopping message leaves its time
- **Listening** keeps audio only in memory.
- **Backups:** off (`allowBackup=false`). "Delete everything" keeps only
  the models.

## 12. The two flavors

| | full | play |
|---|---|---|
| Signed with | the debug key | the upload key (Play re-signs) |
| Speech model | in the APK | downloaded |
| SMS history (`READ_SMS`) | yes | no |
| WhatsApp's media folder | all-files access | one folder picked in Android's picker (`WhatsAppFolder`) |
| Exact alarms | `USE_EXACT_ALARM`, granted at install | `SCHEDULE_EXACT_ALARM`, the user allows it |
| Battery exemption | Android's dialog | the battery settings screen |

`BuildConfig.PLAY` tells them apart; the play flavor's manifest
(`src/play/AndroidManifest.xml`) removes the permissions Play doesn't allow.
Test builds for the emulator: `assemblePlayRelease -Pdebuggable
-PbundleModel=none`.

## 13. Testing on the Mac

The checks in §10 and the voice requests have tests that ask the same
Gemma file through `llama-server`, the way the phone does (temperature 0,
P("כן") from the first token's log-probabilities):

```
llama-server -m ~/.cache/slm-models/gemma4-e4b-qat-ud-q4kxl.gguf --port 8111 -c 8192 -ngl 99
```

| Test | Variable | Covers |
|---|---|---|
| `MisheardMacTest` | `MISHEARD_LLAMA`, `MISHEARD_WORDS` | Misheard words, a call's tasks |
| `MessageTasksMacTest` | `MESSAGES_LLAMA` | One-to-one: whose, and to do or only to answer |
| `ChatSummaryMacTest` | `SUMMARY_LLAMA` | A chat's whole summary, then MessageTasks, as the phone runs them |
| `RollingMacTest` | `ROLLING_LLAMA` | Conversations summarized in parts: moved, cancelled, nothing made twice |
| `OverEagerMacTest` | `EAGER_LLAMA` (`EAGER_VARIANTS` for the wordings tried) | Calls' and groups' tasks and events: real, or only talked about |
| `ShoppingMacTest` | (see the test) | The open shopping list |
| `VoiceRequestsMacTest` | `VOICE_LLAMA` | Requests said aloud |
| `AgentsMacTest` | `AGENTS_LLAMA`, `AGENTS_RUNS`, `AGENTS_ONLY` (chats, voice, search, help) | Today's code against the agents on a labelled set: found, extra, wrong owner, seconds |

Without the variable, each returns at once, so the normal suite (`./gradlew
testPlayReleaseUnitTest`) doesn't need the server.

## 14. Known gaps and leftovers

- **Calls have at most 2 speakers.** `Settings.speakers` is fixed at 2, so
  a third voice is joined to the closer of the two (and `Diarization`'s
  AUTO_THRESHOLD is used only when no group has 3 s of speech for a voiceprint).
- **A call's tasks have no sources.** They don't go through
  `Chats.withSources`, so Dedup's prompt calls new call events "from
  messages", and "מה יצר את המשימה?" has only the summary's "why" for them.
- **PDFs aren't read as text.** They're read as pictures, up to 3 pages.
- **The "only what I asked to know" path is unreachable.**
  `Profiles.load` makes every contact "הכול" (0.9.27), so `watchChat` and
  the `ALERT` profile never run.
- **Leftovers:**
  - `Settings.summaries`, `liveDuringCalls` and `speakers` are constants.
  - `Summaries.firstSentence` has no callers.
  - The summary prompt's "להמשך" line is stripped for calls.
  - `Backlog`'s comment says the speech model is in the APK; that's true
    only for the full flavor.
  - The wake lock is still tagged "CallTranscripts".
  - `MessageListener`'s voice-only delay is dead code, since chats are
    always summarized.
- **Not in this app:** the iPhone version and the home server (ROADMAP.md).
