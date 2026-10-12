# transcript

Offline audio transcription using [whisper.cpp](https://github.com/ggerganov/whisper.cpp) — no cloud API, no account.

- **[INSTALL.md](INSTALL.md)** — setup and usage guide. Start here.
- **[install.sh](install.sh)** / **[install.bat](install.bat)** — one-command installer (macOS / Windows): installs or downloads whisper-cli + ffmpeg, fetches the speaker-labelling engine, and verifies Python. Add `--start` (`-Start` on Windows) to launch the UI in one go.
- **[start.sh](start.sh)** / **[start.bat](start.bat)** — launches the web UI.
- **[app/transcribe.py](app/transcribe.py)** — the CLI tool. Give it an audio file, get back a `.txt` transcript plus a `.json` of timestamped segments. `-s 2` adds speaker labels.
- **[app/diarize.py](app/diarize.py)** — speaker labels ("who spoke when") via a prebuilt [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) binary, downloaded on first use.
- **[app/webui.py](app/webui.py)** + **[app/webui.html](app/webui.html)** — local web UI on top of the same logic. Drag-and-drop a file, watch the transcript stream in per chunk, then play the recording side by side with its speaker-labelled transcript (click a line to jump there; the current line follows playback). Stdlib only, no pip.
- **[android/](android/README.md)** — Android app: transcribes phone calls on the phone itself (same engines), automatically after each call, with the same side-by-side player.
- **[perfect-spouse/](perfect-spouse/README.md)** — "שמתי לב" (Perfect Spouse): a Hebrew consumer app on the Android app's engine — follows the people who matter to you across calls and WhatsApp, reminds you of what they asked, and keeps the details worth remembering. No technical settings; first start downloads the models and walks through the permissions.
- **[ios/](ios/README.md)** — iPhone app: the same engines; recordings are shared into it from Notes, since iOS doesn't let apps access calls. Install and usage guide: **[ios/INSTALL.md](ios/INSTALL.md)**.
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
