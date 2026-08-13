# transcript

Offline audio transcription using [whisper.cpp](https://github.com/ggerganov/whisper.cpp) — no cloud API, no account.

- **[INSTALL.md](INSTALL.md)** — setup and usage guide. Start here.
- **[app/transcribe.py](app/transcribe.py)** — the CLI tool. Give it an audio file, get back a `.txt` transcript.
- **[SETUP.md](SETUP.md)** — background notes on how this approach was worked out (corporate-network gotchas, model selection, etc.)
- **[scripts/run_chunks.sh](scripts/run_chunks.sh)** — the original bash prototype `transcribe.py` was built from. Kept for reference; use `transcribe.py` instead.
- **[transcripts/](transcripts/)** — transcript output from an example recording.

## Quick start

```bash
brew install whisper-cpp ffmpeg
python3 app/transcribe.py recording.m4a -l he
```

See [INSTALL.md](INSTALL.md) for full details.
