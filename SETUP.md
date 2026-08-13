# Local Hebrew (or any-language) audio transcription setup

Working recipe for transcribing long audio recordings fully offline, using
`whisper.cpp` via Homebrew. No cloud API, no corporate-network dependency
beyond Homebrew + Hugging Face (both reachable even when the pip/Artifactory
mirror is not).

> **Historical note:** these are the original working-it-out notes; the
> current setup guide is [INSTALL.md](INSTALL.md). One important correction:
> the "5–30+ min per 5-minute chunk" figure below came from an x86 Homebrew
> build running under Rosetta on an Apple Silicon Mac (CPU-only, no Metal).
> The ARM-native build (`/opt/homebrew`) uses the GPU and is drastically
> faster — see "GPU acceleration" in INSTALL.md.

## Why this path (context for future-me)

- `pip install openai-whisper` / `pip install mlx-whisper` FAILED — the
  corporate pip index (`artifact.intuit.com`) times out reaching PyPI for
  these packages. Don't waste time retrying pip.
- `brew install whisper-cpp` WORKS — Homebrew's registry is unaffected.
- Model weights are downloaded separately from Hugging Face
  (`huggingface.co`), which IS reachable.
- Use the **plain** model file (e.g. `ggml-medium.bin`), NOT the `.en`
  suffixed one (`ggml-medium.en.bin`) — the `.en` variant is English-only and
  will just emit `(speaking in foreign language)` for Hebrew or any other
  non-English audio.
- Pass `-l he` explicitly for Hebrew (or the right ISO 639-1 code for your
  language) — don't rely on auto-detect, it's less reliable.
- The `medium` model is noticeably slow on CPU (roughly 5–30+ min of wall
  time per 5-minute chunk on this Mac, highly variable). For an hour-long
  recording, budget several hours total if you want `medium`-level accuracy.
  A `small` or `base` model is much faster but less accurate — worth trying
  first if speed matters more than precision.
- **Chunk long recordings** (e.g. 5-minute segments via `ffmpeg -f segment`)
  rather than running whisper on the whole file at once. Occasionally whisper
  gets stuck in a repetition loop on a hard stretch of audio; chunking limits
  the damage to one segment instead of hanging the whole job, and lets you
  resume from wherever it left off.

## One-time setup

```bash
brew install whisper-cpp
```

This installs `whisper-cli` (the CLI binary) to `/usr/local/bin/whisper-cli`.

Download a model (multilingual, NOT the `.en` variant):

```bash
curl -L -o ~/ggml-medium.bin \
  "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium.bin"
```

Model size/speed/accuracy tradeoff — swap `medium` for `small` or `base` in
the URL above and below if you want faster, less accurate transcription.
Sizes: `base` ~148MB, `small` ~488MB, `medium` ~1.5GB.

## Transcribing a recording

1. Convert to 16kHz mono WAV (whisper.cpp's required input format):

```bash
ffmpeg -y -i input.m4a -ar 16000 -ac 1 -c:a pcm_s16le input.wav
```

2. For anything longer than ~10 minutes, split into 5-minute chunks first:

```bash
mkdir -p chunks
ffmpeg -y -i input.wav -f segment -segment_time 300 -c copy chunks/chunk_%03d.wav
```

3. Transcribe each chunk (Hebrew example — change `-l he` for other
   languages, or drop it for auto-detect):

```bash
mkdir -p out
for f in chunks/chunk_*.wav; do
  base=$(basename "$f" .wav)
  [ -s "out/$base.txt" ] && continue   # skip if already done (resumable)
  whisper-cli -m ~/ggml-medium.bin -f "$f" -l he -otxt -of "out/$base" \
    --entropy-thold 2.4 --no-timestamps
done
```

4. Concatenate the chunk transcripts in order:

```bash
cat out/chunk_*.txt > full_transcript.txt
```

## Gotchas hit while building this

- A pip install into a venv that reported "exit code 0" had actually failed
  silently in the background (piped through `tail`, buffering hid the real
  error) — always check output directly, don't trust exit code alone when
  piping through `tail`/`head`.
- `$VIRTUAL_ENV` can silently redirect `pip3`/`python3` into an unrelated
  project's venv if a shell has one activated — check `echo $VIRTUAL_ENV` and
  `which pip3` before installing anything.
- Don't add an aggressive timeout-and-kill guard around whisper-cli calls
  without also protecting against the timeout firing AFTER the process
  already wrote good output — check `[ -s file ]` before overwriting with a
  "failed" placeholder, or you'll clobber a real transcript with a false
  failure marker.
