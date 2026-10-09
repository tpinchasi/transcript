# Installation guide

This app transcribes audio files fully offline using [whisper.cpp](https://github.com/ggerganov/whisper.cpp).
No cloud API keys, no account, no internet needed after the one-time model download.

Works on macOS and Windows. Requires Python 3.9+.

## Quick install (recommended)

One command installs and verifies everything, then tells you how to start.

**macOS:**

```bash
./install.sh
```

**Windows** (cmd or PowerShell, or double-click `install.bat`):

```bat
.\install.bat
```

Useful variants (same flags on Windows, spelled `-Model medium` / `-Start`):

```bash
./install.sh --start          # install, then launch the web UI immediately
./install.sh --model medium   # also pre-download a model so the first
                              # transcription doesn't pause for a ~1.5GB download
```

Then start the app whenever you like:

```bash
./start.sh                    # macOS — web UI at http://localhost:8737
.\start.bat                   # Windows — same thing
```

That's the whole setup. The sections below explain what the installer does
and how to do each step manually if you prefer.

## 1. Install system dependencies

The app needs two external tools:
- `whisper-cli` — the transcription engine (from whisper.cpp)
- `ffmpeg` — used to convert/chunk audio files

### macOS

```bash
brew install whisper-cpp ffmpeg
```

Verify both are on your PATH:

```bash
which whisper-cli ffmpeg
```

Both commands should print a path. If either prints nothing, re-run
`brew install` or check `brew doctor`.

### Windows

`install.bat` handles this automatically: it downloads portable prebuilt
binaries from GitHub releases (whisper.cpp's `whisper-bin-x64.zip` and
BtbN's ffmpeg build) into the repo's `bin\` folder, where the app finds
them without any PATH changes or admin rights. If Python is missing, it
installs it via winget.

Manual alternative: put `whisper-cli.exe` (plus its DLLs) in
`bin\whisper\` and `ffmpeg.exe` in `bin\ffmpeg\`, or install both tools
anywhere on your PATH — the app checks PATH first, then `bin\`.

> **Note:** if your network blocks `pip install` for packages like
> `openai-whisper` or `mlx-whisper` (common on locked-down corporate
> networks), that's fine — this app doesn't use pip-installed whisper at
> all. It only needs the `whisper-cli` binary from Homebrew, which uses a
> different package registry.

## 2. No Python packages required

`app/transcribe.py` uses only the Python standard library — nothing to
`pip install`. Any Python 3.9+ works.

Check your Python version:

```bash
python3 --version
```

## 3. Run it

### Web UI (easiest)

```bash
./start.sh        # macOS
.\start.bat       # Windows
```

This opens `http://localhost:8737` in your browser. Drag in an audio or
video file, pick the language, model and number of speakers, and hit
**Transcribe**. You get a per-chunk progress bar, and the transcript
appears live as each 5-minute chunk finishes — no need to wait for the
whole file.

When it's done, the recording opens in a player view: the audio on one
side, the transcript on the other, split into speaker turns ("Speaker 1",
"Speaker 2", ...) with timestamps. Click any line to play from there; the
line being played is highlighted and scrolled into view. Click a speaker's
name to rename them (e.g. "Me" / "Dana") — the saved transcript is updated
too. Every recording you transcribe is listed on the home page under
**Recordings**.

Each recording is saved in `transcripts/` as three files: the audio,
`NAME.txt` (readable transcript) and `NAME.json` (timestamped segments
with speakers, used by the player view).

The server listens on `127.0.0.1` only — nothing is exposed to the
network, and the audio never leaves your machine. Options:

```bash
./start.sh --port 9000        # use a different port
./start.sh --no-browser       # don't auto-open the browser
```

(Same flags work on Windows: `.\start.bat --port 9000`.)

### CLI

```bash
python3 app/transcribe.py path/to/recording.m4a -l he
```

- `-l he` sets the spoken language to Hebrew. Use the appropriate
  [ISO 639-1 code](https://en.wikipedia.org/wiki/List_of_ISO_639_language_codes)
  for your recording (e.g. `en` for English), or omit `-l` entirely to let
  whisper auto-detect the language.
- The first run downloads the model (~1.5GB for the default `medium` model)
  to `~/.cache/whisper-models/` — this only happens once.
- Output is written next to the input file by default
  (`recording.m4a` → `recording.txt` + `recording.json`), or specify
  `-o output.txt` to choose your own path. The `.json` holds timestamped
  segments (and speakers, with `-s`).
- `-s 2` labels who is speaking, for a recording with two speakers (e.g.
  a phone call). Use the actual number of speakers, or `-s auto` to let it
  guess (less reliable). Off by default in the CLI.

Full usage:

```bash
python3 app/transcribe.py --help
```

```
usage: transcribe.py [-h] [-o OUTPUT] [-l LANGUAGE] [-m {tiny,base,small,medium,large-v3}] [-s N|auto|off] input

positional arguments:
  input                 Path to the input audio/video file

options:
  -o, --output OUTPUT   Output .txt path (default: <input>.txt)
  -l, --language LANG   Language code, e.g. 'he', 'en'. Omit to auto-detect.
  -m, --model MODEL     Model size (default: medium)
  -s, --speakers N|auto|off
                        Label who is speaking: the number of speakers (2 for a
                        phone call), 'auto' to detect it, or 'off' (default)
```

## Choosing a model size

| Model      | Size   | Speed        | Accuracy   |
|------------|--------|--------------|------------|
| `tiny`     | ~75MB  | fastest      | lowest     |
| `base`     | ~148MB | fast         | low        |
| `small`    | ~488MB | medium       | good       |
| `medium`   | ~1.5GB | slow         | very good  |
| `large-v3` | ~3GB   | slowest      | best       |

`medium` (the default) is a good balance for most recordings. The
speed/accuracy table above assumes GPU acceleration (see the next
section) — with it, `medium` handles long recordings comfortably. On
plain CPU (or, worse, a Rosetta x86 build on an Apple Silicon Mac),
`medium` can take many times the audio's duration; if you're stuck on
CPU, use `small` or `base` first for a quick rough draft.

Switch models with `-m`:

```bash
python3 app/transcribe.py recording.m4a -l he -m small
```

## GPU acceleration

whisper.cpp uses the GPU **by default** whenever the installed build
supports one — there's no flag to pass in this app.

- **macOS (Apple Silicon)** — the ARM-native Homebrew build uses the
  Metal GPU automatically. The catch: if Homebrew was installed under
  Rosetta (Intel Homebrew at `/usr/local`), you get an x86 CPU-only
  binary that's dramatically slower. `install.sh` detects this and
  prefers the native Homebrew at `/opt/homebrew`, and the app itself
  prefers `/opt/homebrew/bin` binaries on Apple Silicon regardless of
  PATH order. In a quick benchmark on an M4 Pro, the native+Metal build
  was ~8× faster than the Rosetta build on the tiny model — and the gap
  widens on the larger, compute-bound models.
- **Windows (NVIDIA)** — install the CUDA build instead:

  ```bat
  .\install.bat -Gpu
  ```

  Requires an NVIDIA GPU with a recent driver; the download is a few
  hundred MB because it bundles the CUDA libraries. Safe to re-run over
  a CPU install — it replaces `bin\whisper\`. No AMD/Intel-GPU build is
  published for Windows, so those machines stay on CPU.
- **Verify it's using the GPU** — run the engine directly and look for a
  GPU line in the log, e.g. `ggml_metal_device_init: GPU name: ... M4 Pro`
  (macOS) or CUDA device info (Windows):

  ```bash
  whisper-cli -m ~/.cache/whisper-models/ggml-tiny.bin -f some.wav 2>&1 | grep -i gpu
  ```

## Speaker labels

Speaker labels ("diarization") use [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx):
a prebuilt binary (into `bin/`) and two small models (pyannote speaker
segmentation + a speaker-embedding model, into `~/.cache/diarization-models/`),
about 50MB in total. The installer fetches them; otherwise they download
on first use. Like whisper, they run fully offline.

Tips:

- **Give the number of speakers when you know it** — 2 for a phone call.
  Auto-detect works, but can split one person into two or merge similar
  voices.
- Labels are per recording: "Speaker 1" is simply whoever spoke first.
  Rename them in the player view.
- A phone-call recording mixes both sides into one channel, so labels come
  from voice differences alone. Expect most turns to be right but some
  short replies ("yes", "ok") to land on the wrong speaker.
- Diarization runs on the CPU at roughly 10× real time (a 5-minute call
  takes ~30s), in parallel with whisper on the GPU.

## How it works

1. Converts the input file to 16kHz mono WAV (`ffmpeg`).
2. Splits it into 5-minute chunks (limits how much of the transcript is
   lost if whisper gets stuck on a difficult stretch of audio, and keeps
   memory/CPU usage per chunk bounded).
3. Runs `whisper-cli` on each chunk in turn, keeping each segment's
   timestamps (shifted by the chunk's offset in the full recording).
4. If speaker labels are on: meanwhile runs speaker diarization on the
   whole recording, then labels each segment with the speaker who talks
   during it — splitting a segment where whisper ran two speakers' lines
   together.
5. Writes the combined `.txt` transcript and the `.json` segments.

Temporary files (converted WAV, chunks) are written to a temp directory
that's automatically cleaned up after the run — only the final `.txt` and
`.json` outputs remain.

## Troubleshooting

- **`whisper-cli not found on PATH`** — re-run `brew install whisper-cpp`
  and confirm `which whisper-cli` prints a path.
- **`ffmpeg not found on PATH`** — re-run `brew install ffmpeg`.
- **Transcript shows `(speaking in foreign language)` instead of real
  text** — you're using an English-only model file. This shouldn't happen
  with this script (it always downloads the multilingual variant), but if
  you're troubleshooting manually, make sure you're not passing a
  `ggml-*.en.bin` file to `whisper-cli`.
- **Output looks garbled or repeats the same phrase over and over** — this
  is a known whisper failure mode on some audio (long silences, background
  noise, music). It's usually contained to one 5-minute chunk since this
  script processes chunks independently — check which chunk looks wrong and
  consider re-running just that stretch with a different `-m` model size.
- **It's taking forever** — first check you're actually on a GPU build
  (see "GPU acceleration" above); on Apple Silicon especially, verify
  you're running `/opt/homebrew/bin/whisper-cli` and not a Rosetta build
  from `/usr/local`. If you're genuinely stuck on CPU, try `-m small` or
  `-m base` for a much faster (if less accurate) pass.
- **(Windows) `install.bat` download fails** — GitHub release downloads
  redirect to `release-assets.githubusercontent.com`; if your network
  proxy blocks that host, download the two zips manually (URLs are at the
  top of `install.ps1`) and place `whisper-cli.exe` + its DLLs in
  `bin\whisper\` and `ffmpeg.exe` in `bin\ffmpeg\`.
- **"No speaker labels: ..." warning** — the transcript is fine, but the
  speaker-labelling engine couldn't be downloaded or run; the message says
  why. Downloads come from GitHub releases (same hosts as the Windows
  install). Re-running the transcription retries the download.
- **(Windows) "running scripts is disabled on this system"** — use the
  `.bat` wrappers (`install.bat` / `start.bat`) rather than invoking the
  `.ps1` files directly; they bypass the PowerShell execution policy for
  just that run.
