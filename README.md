# transcript

Offline audio transcription using [whisper.cpp](https://github.com/ggerganov/whisper.cpp) — no cloud API, no account.

- **[INSTALL.md](INSTALL.md)** — setup and usage guide. Start here.
- **[install.sh](install.sh)** / **[install.bat](install.bat)** — one-command installer (macOS / Windows): installs or downloads whisper-cli + ffmpeg and verifies Python. Add `--start` (`-Start` on Windows) to launch the UI in one go.
- **[start.sh](start.sh)** / **[start.bat](start.bat)** — launches the web UI.
- **[app/transcribe.py](app/transcribe.py)** — the CLI tool. Give it an audio file, get back a `.txt` transcript.
- **[app/webui.py](app/webui.py)** — local web UI on top of the same logic. Drag-and-drop a file, watch the transcript stream in per chunk. Stdlib only, no pip.
- **[SETUP.md](SETUP.md)** — background notes on how this approach was worked out (corporate-network gotchas, model selection, etc.)
- **[scripts/run_chunks.sh](scripts/run_chunks.sh)** — the original bash prototype `transcribe.py` was built from. Kept for reference; use `transcribe.py` instead.
- **[transcripts/](transcripts/)** — transcript output from an example recording.

## Quick start

macOS:

```bash
./install.sh   # installs/verifies whisper-cpp, ffmpeg, Python — one time
./start.sh     # web UI at http://localhost:8737
```

Windows:

```bat
.\install.bat
.\start.bat
```

Or use the CLI directly:

```bash
python3 app/transcribe.py recording.m4a -l he
```

See [INSTALL.md](INSTALL.md) for full details.
