#!/usr/bin/env python3
"""
Local web UI for the offline transcription tool.

Usage:
    python3 webui.py [--port 8737]

Then open http://localhost:8737 — drop in an audio file, pick a language,
model and speaker count, and watch the transcript come in chunk by chunk.
Finished transcripts open in a player view: the recording next to its
timestamped, speaker-labelled transcript.

Stdlib only (http.server) — no pip packages, since the corporate pip
mirror is unreliable (see ../SETUP.md). Reuses the transcription logic
from transcribe.py; each recording is saved to ../transcripts/ as the
audio file plus NAME.txt (readable transcript) and NAME.json (segments).
"""

from __future__ import annotations

import argparse
import json
import mimetypes
import re
import threading
import urllib.parse
import uuid
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from transcribe import MODEL_URLS, run_pipeline, write_outputs

TRANSCRIPTS_DIR = Path(__file__).resolve().parent.parent / "transcripts"

# job id -> state dict; mutated by worker threads, read by /api/status
JOBS: dict[str, dict] = {}
JOBS_LOCK = threading.Lock()


def safe_stem(filename: str) -> str:
    stem = Path(filename).stem or "transcript"
    return re.sub(r"[^\w.-]+", "_", stem)


def unique_stem(stem: str) -> str:
    """A stem not yet used by any transcript or recording in TRANSCRIPTS_DIR."""
    TRANSCRIPTS_DIR.mkdir(parents=True, exist_ok=True)
    taken = {p.stem for p in TRANSCRIPTS_DIR.iterdir()}
    candidate, n = stem, 2
    while candidate in taken:
        candidate = f"{stem}_{n}"
        n += 1
    return candidate


def transcript_json(name: str) -> Path | None:
    """NAME.json in TRANSCRIPTS_DIR, or None for a missing or unsafe name."""
    if not re.fullmatch(r"[\w][\w.-]*", name):
        return None
    path = TRANSCRIPTS_DIR / f"{name}.json"
    return path if path.is_file() else None


def run_job(
    job_id: str, audio_bytes: bytes, filename: str, language: str | None, model_name: str, speakers: int
) -> None:
    job = JOBS[job_id]

    def update(**kw):
        with JOBS_LOCK:
            job.update(kw)

    def on_chunk(done: int, total: int, segments: list) -> None:
        update(done_chunks=done, total_chunks=total, text="\n".join(s["text"] for s in segments))

    # Keep the recording next to its transcript so the player can serve it.
    stem = unique_stem(safe_stem(filename))
    audio_path = TRANSCRIPTS_DIR / (stem + Path(filename).suffix.lower())
    audio_path.write_bytes(audio_bytes)
    try:
        result = run_pipeline(
            audio_path, model_name, language, speakers,
            progress=lambda msg: update(stage=msg), on_chunk=on_chunk,
        )
        result["audio"] = audio_path.name
        output_path = TRANSCRIPTS_DIR / f"{stem}.txt"
        write_outputs(result, output_path)
        update(status="done", stage="Done", output_path=str(output_path), name=stem)
    except BaseException as e:
        audio_path.unlink(missing_ok=True)
        # transcribe.py helpers exit() on missing tools; the message is the error
        msg = str(e) if isinstance(e, SystemExit) else f"{type(e).__name__}: {e}"
        update(status="error", stage="Failed", error=msg)


def list_transcripts() -> list[dict]:
    if not TRANSCRIPTS_DIR.is_dir():
        return []
    items = []
    for path in sorted(TRANSCRIPTS_DIR.glob("*.json"), key=lambda p: p.stat().st_mtime, reverse=True):
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
        items.append({
            "name": path.stem,
            "created": path.stat().st_mtime,
            "duration": data.get("duration"),
            "speakers": len(data.get("speakers") or []),
            "has_audio": bool(data.get("audio")),
        })
    return items


AUDIO_TYPES = {".m4a": "audio/mp4", ".mp3": "audio/mpeg", ".wav": "audio/wav", ".ogg": "audio/ogg",
               ".opus": "audio/ogg", ".amr": "audio/amr", ".aac": "audio/aac", ".flac": "audio/flac",
               ".mp4": "video/mp4", ".webm": "audio/webm"}


PAGE = (Path(__file__).resolve().parent / "webui.html").read_text(encoding="utf-8")


class Handler(BaseHTTPRequestHandler):
    def _send(self, code: int, body: bytes, content_type: str) -> None:
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _json(self, code: int, obj: dict) -> None:
        self._send(code, json.dumps(obj).encode(), "application/json")

    def _query(self) -> dict:
        return {k: v[0] for k, v in urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query).items()}

    def do_GET(self) -> None:
        path = urllib.parse.urlparse(self.path).path
        q = self._query()
        if path == "/":
            self._send(200, PAGE.encode(), "text/html; charset=utf-8")
        elif path == "/api/status":
            with JOBS_LOCK:
                job = dict(JOBS.get(q.get("id", "")) or {})
            if not job:
                self._json(404, {"error": "unknown job"})
            else:
                self._json(200, job)
        elif path == "/api/transcripts":
            self._send(200, json.dumps(list_transcripts()).encode(), "application/json")
        elif path in ("/api/transcript", "/api/text", "/api/audio"):
            json_path = transcript_json(q.get("name", ""))
            if not json_path:
                self._json(404, {"error": "unknown transcript"})
            elif path == "/api/transcript":
                self._send(200, json_path.read_bytes(), "application/json")
            elif path == "/api/text":
                self._send(200, json_path.with_suffix(".txt").read_bytes(), "text/plain; charset=utf-8")
            else:
                self._send_audio(json_path)
        else:
            self._send(404, b"not found", "text/plain")

    def _send_audio(self, json_path: Path) -> None:
        """Serve the recording, honouring Range requests (browsers need them
        to seek in an <audio> element)."""
        audio = json.loads(json_path.read_text(encoding="utf-8")).get("audio")
        root = TRANSCRIPTS_DIR.resolve()
        path = (root / audio).resolve() if audio else None
        if not path or path.parent != root or not path.is_file():
            self._send(404, b"recording not found", "text/plain")
            return
        size = path.stat().st_size
        ctype = AUDIO_TYPES.get(path.suffix.lower()) or mimetypes.guess_type(path.name)[0] or "application/octet-stream"
        start, end = 0, size - 1
        m = re.fullmatch(r"bytes=(\d*)-(\d*)", self.headers.get("Range", ""))
        if m and (m[1] or m[2]):
            if m[1]:
                start = int(m[1])
                end = min(int(m[2]), size - 1) if m[2] else size - 1
            else:  # "bytes=-N": the last N bytes
                start = max(0, size - int(m[2]))
            if start > end:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.end_headers()
                return
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        else:
            self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        try:
            with open(path, "rb") as f:
                f.seek(start)
                remaining = end - start + 1
                while remaining > 0:
                    chunk = f.read(min(remaining, 1 << 20))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    remaining -= len(chunk)
        except (BrokenPipeError, ConnectionResetError):
            pass  # the browser cancels audio requests when seeking

    def do_POST(self) -> None:
        path = urllib.parse.urlparse(self.path).path
        q = self._query()
        length = int(self.headers.get("Content-Length") or 0)
        if path == "/api/speakers":
            self._rename_speakers(q.get("name", ""), self.rfile.read(length))
            return
        if path != "/api/transcribe":
            self._send(404, b"not found", "text/plain")
            return
        filename = q.get("filename", "recording")
        language = q.get("language") or None
        model = q.get("model", "medium")
        if model not in MODEL_URLS:
            self._json(400, {"error": f"unknown model {model!r}"})
            return
        speakers = {"off": 0, "auto": -1}.get(q.get("speakers", "off"))
        if speakers is None:
            speakers = int(q["speakers"]) if q["speakers"].isdigit() and int(q["speakers"]) > 0 else 0
        if length <= 0:
            self._json(400, {"error": "empty upload"})
            return
        audio_bytes = self.rfile.read(length)

        job_id = uuid.uuid4().hex[:12]
        with JOBS_LOCK:
            JOBS[job_id] = {
                "status": "running", "stage": "Starting...",
                "done_chunks": 0, "total_chunks": 0, "text": "",
            }
        threading.Thread(
            target=run_job, args=(job_id, audio_bytes, filename, language, model, speakers), daemon=True
        ).start()
        self._json(200, {"id": job_id})

    def _rename_speakers(self, name: str, body: bytes) -> None:
        """Body: JSON list of display names, one per speaker. Rewrites both
        the .json and the .txt so they stay in sync."""
        json_path = transcript_json(name)
        if not json_path:
            self._json(404, {"error": "unknown transcript"})
            return
        data = json.loads(json_path.read_text(encoding="utf-8"))
        try:
            names = json.loads(body)
        except ValueError:
            names = None
        if (not isinstance(names, list) or len(names) != len(data.get("speakers") or [])
                or not all(isinstance(n, str) and n.strip() for n in names)):
            self._json(400, {"error": "expected a list with one non-empty name per speaker"})
            return
        data["speakers"] = [n.strip()[:60] for n in names]
        write_outputs(data, json_path.with_suffix(".txt"))
        self._json(200, data)

    def log_message(self, fmt: str, *args) -> None:
        pass  # keep the console quiet; transcription progress prints instead


def main() -> None:
    parser = argparse.ArgumentParser(description="Web UI for offline whisper.cpp transcription.")
    parser.add_argument("--port", type=int, default=8737)
    parser.add_argument("--no-browser", action="store_true", help="Don't auto-open the browser")
    args = parser.parse_args()

    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    url = f"http://localhost:{args.port}"
    print(f"Transcription UI running at {url}  (Ctrl-C to stop)")
    if not args.no_browser:
        webbrowser.open(url)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")


if __name__ == "__main__":
    main()
