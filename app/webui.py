#!/usr/bin/env python3
"""
Local web UI for the offline transcription tool.

Usage:
    python3 webui.py [--port 8737]

Then open http://localhost:8737 — drop in an audio file, pick a language
and model, and watch the transcript come in chunk by chunk.

Stdlib only (http.server) — no pip packages, since the corporate pip
mirror is unreliable (see ../SETUP.md). Reuses the transcription logic
from transcribe.py; finished transcripts are saved to ../transcripts/.
"""

from __future__ import annotations

import argparse
import json
import re
import tempfile
import threading
import urllib.parse
import uuid
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from transcribe import (
    MODEL_URLS,
    convert_to_wav,
    ensure_model,
    find_ffmpeg,
    find_whisper_cli,
    split_into_chunks,
    transcribe_chunk,
)

TRANSCRIPTS_DIR = Path(__file__).resolve().parent.parent / "transcripts"

# job id -> state dict; mutated by worker threads, read by /api/status
JOBS: dict[str, dict] = {}
JOBS_LOCK = threading.Lock()


def safe_stem(filename: str) -> str:
    stem = Path(filename).stem or "transcript"
    return re.sub(r"[^\w.-]+", "_", stem)


def unique_output_path(stem: str) -> Path:
    TRANSCRIPTS_DIR.mkdir(parents=True, exist_ok=True)
    candidate = TRANSCRIPTS_DIR / f"{stem}.txt"
    n = 2
    while candidate.exists():
        candidate = TRANSCRIPTS_DIR / f"{stem}_{n}.txt"
        n += 1
    return candidate


def run_job(job_id: str, audio_bytes: bytes, filename: str, language: str | None, model_name: str) -> None:
    job = JOBS[job_id]

    def update(**kw):
        with JOBS_LOCK:
            job.update(kw)

    try:
        whisper_cli = find_whisper_cli()
        ffmpeg = find_ffmpeg()

        update(stage="Preparing model...")
        model_path = ensure_model(model_name, progress=lambda msg: update(stage=msg))

        with tempfile.TemporaryDirectory(prefix="transcribe_web_") as tmp:
            work_dir = Path(tmp)
            input_path = work_dir / ("input" + (Path(filename).suffix or ".bin"))
            input_path.write_bytes(audio_bytes)

            update(stage="Converting audio to 16kHz mono WAV...")
            wav_path = convert_to_wav(ffmpeg, input_path, work_dir)

            update(stage="Splitting into 5-minute chunks...")
            chunks = split_into_chunks(ffmpeg, wav_path, work_dir)
            update(total_chunks=len(chunks))

            parts: list[str] = []
            for i, chunk_path in enumerate(chunks, 1):
                update(stage=f"Transcribing chunk {i}/{len(chunks)}...", done_chunks=i - 1)
                parts.append(transcribe_chunk(whisper_cli, model_path, chunk_path, language))
                update(done_chunks=i, text="\n".join(parts).strip())

        output_path = unique_output_path(safe_stem(filename))
        output_path.write_text("\n".join(parts), encoding="utf-8")
        update(status="done", stage="Done", output_path=str(output_path))
    except SystemExit as e:  # transcribe.py helpers exit() on missing tools
        update(status="error", stage="Failed", error=str(e))
    except Exception as e:
        update(status="error", stage="Failed", error=f"{type(e).__name__}: {e}")


PAGE = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Transcribe</title>
<style>
  :root {
    --bg: #f6f5f2; --panel: #ffffff; --ink: #23211c; --muted: #7a766c;
    --line: #e4e1d8; --accent: #2f6b4f; --accent-ink: #ffffff; --err: #a33a2a;
  }
  @media (prefers-color-scheme: dark) {
    :root {
      --bg: #191817; --panel: #211f1e; --ink: #ece9e2; --muted: #99948a;
      --line: #35322e; --accent: #4d9974; --accent-ink: #10130f; --err: #d9705d;
    }
  }
  * { box-sizing: border-box; }
  body {
    margin: 0; background: var(--bg); color: var(--ink);
    font: 16px/1.55 -apple-system, "Segoe UI", sans-serif;
  }
  main { max-width: 780px; margin: 0 auto; padding: 40px 20px 80px; }
  h1 { font-size: 22px; margin: 0 0 4px; }
  .sub { color: var(--muted); font-size: 14px; margin: 0 0 28px; }
  #drop {
    border: 2px dashed var(--line); border-radius: 12px; background: var(--panel);
    padding: 44px 20px; text-align: center; cursor: pointer;
    transition: border-color .15s, background .15s;
  }
  #drop.hover { border-color: var(--accent); }
  #drop strong { display: block; margin-bottom: 4px; }
  #drop .hint { color: var(--muted); font-size: 14px; }
  #fileName { margin-top: 10px; font-size: 14px; color: var(--accent); font-weight: 600; }
  .controls { display: flex; gap: 14px; flex-wrap: wrap; align-items: flex-end; margin: 20px 0 0; }
  .field { display: flex; flex-direction: column; gap: 4px; }
  .field label { font-size: 12px; color: var(--muted); text-transform: uppercase; letter-spacing: .04em; }
  select {
    background: var(--panel); color: var(--ink); border: 1px solid var(--line);
    border-radius: 8px; padding: 8px 10px; font-size: 15px;
  }
  .note { font-size: 12.5px; color: var(--muted); margin-top: 8px; }
  button#go {
    margin-left: auto; background: var(--accent); color: var(--accent-ink);
    border: none; border-radius: 8px; padding: 10px 22px; font-size: 15px;
    font-weight: 600; cursor: pointer;
  }
  button#go:disabled { opacity: .45; cursor: default; }
  #status { margin-top: 28px; display: none; }
  #stage { font-size: 14px; color: var(--muted); margin-bottom: 8px; }
  #bar { height: 8px; border-radius: 4px; background: var(--line); overflow: hidden; }
  #fill { height: 100%; width: 0; background: var(--accent); transition: width .4s; }
  #error { color: var(--err); margin-top: 16px; white-space: pre-wrap; display: none; }
  #result { display: none; margin-top: 28px; }
  #result .bar-row { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
  #result h2 { font-size: 15px; margin: 0; flex: 1; }
  #savedTo { font-size: 12.5px; color: var(--muted); }
  .mini {
    background: var(--panel); border: 1px solid var(--line); color: var(--ink);
    border-radius: 7px; padding: 6px 12px; font-size: 13px; cursor: pointer;
  }
  #text {
    background: var(--panel); border: 1px solid var(--line); border-radius: 10px;
    padding: 18px 20px; white-space: pre-wrap; font-size: 16px; min-height: 60px;
  }
</style>
</head>
<body>
<main>
  <h1>Transcribe</h1>
  <p class="sub">Offline transcription with whisper.cpp — nothing leaves this machine.</p>

  <div id="drop">
    <strong>Drop an audio or video file here</strong>
    <span class="hint">or click to choose one</span>
    <div id="fileName"></div>
  </div>
  <input type="file" id="file" hidden>

  <div class="controls">
    <div class="field">
      <label for="lang">Language</label>
      <select id="lang">
        <option value="he" selected>Hebrew</option>
        <option value="en">English</option>
        <option value="">Auto-detect</option>
      </select>
    </div>
    <div class="field">
      <label for="model">Model</label>
      <select id="model">
        <option value="tiny">tiny — fastest</option>
        <option value="base">base</option>
        <option value="small">small</option>
        <option value="medium" selected>medium — best accuracy</option>
        <option value="large-v3">large-v3 — slowest</option>
      </select>
    </div>
    <button id="go" disabled>Transcribe</button>
  </div>
  <p class="note">medium is the accuracy/speed sweet spot; it's fast with a GPU build (Metal/CUDA — see INSTALL.md) but slow on plain CPU. Explicit language beats auto-detect.</p>

  <div id="status">
    <div id="stage"></div>
    <div id="bar"><div id="fill"></div></div>
  </div>
  <div id="error"></div>

  <div id="result">
    <div class="bar-row">
      <h2>Transcript</h2>
      <span id="savedTo"></span>
      <button class="mini" id="copy">Copy</button>
      <button class="mini" id="download">Download .txt</button>
    </div>
    <div id="text" dir="auto"></div>
  </div>
</main>
<script>
const $ = id => document.getElementById(id);
let file = null, jobId = null, poller = null;

$('drop').onclick = () => $('file').click();
$('file').onchange = () => setFile($('file').files[0]);
$('drop').ondragover = e => { e.preventDefault(); $('drop').classList.add('hover'); };
$('drop').ondragleave = () => $('drop').classList.remove('hover');
$('drop').ondrop = e => {
  e.preventDefault(); $('drop').classList.remove('hover');
  if (e.dataTransfer.files.length) setFile(e.dataTransfer.files[0]);
};

function setFile(f) {
  if (!f) return;
  file = f;
  $('fileName').textContent = f.name + ' (' + (f.size / 1048576).toFixed(1) + ' MB)';
  $('go').disabled = false;
}

$('go').onclick = async () => {
  $('go').disabled = true;
  $('error').style.display = 'none';
  $('result').style.display = 'none';
  $('status').style.display = 'block';
  $('stage').textContent = 'Uploading...';
  $('fill').style.width = '0';
  const params = new URLSearchParams({
    filename: file.name, language: $('lang').value, model: $('model').value,
  });
  try {
    const res = await fetch('/api/transcribe?' + params, { method: 'POST', body: file });
    if (!res.ok) throw new Error(await res.text());
    jobId = (await res.json()).id;
    poller = setInterval(poll, 1500);
  } catch (err) {
    fail(err.message);
  }
};

async function poll() {
  let job;
  try {
    job = await (await fetch('/api/status?id=' + jobId)).json();
  } catch { return; } // transient — keep polling
  $('stage').textContent = job.stage;
  if (job.total_chunks) {
    $('fill').style.width = (100 * job.done_chunks / job.total_chunks) + '%';
  }
  if (job.text) {
    $('result').style.display = 'block';
    $('text').textContent = job.text;
  }
  if (job.status === 'done') {
    clearInterval(poller);
    $('status').style.display = 'none';
    $('savedTo').textContent = 'saved to ' + job.output_path;
    $('go').disabled = false;
  } else if (job.status === 'error') {
    clearInterval(poller);
    fail(job.error);
  }
}

function fail(msg) {
  $('status').style.display = 'none';
  $('error').style.display = 'block';
  $('error').textContent = msg;
  $('go').disabled = false;
}

$('copy').onclick = () => navigator.clipboard.writeText($('text').textContent);
$('download').onclick = () => {
  const blob = new Blob([$('text').textContent], { type: 'text/plain;charset=utf-8' });
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = (file ? file.name.replace(/\\.[^.]+$/, '') : 'transcript') + '.txt';
  a.click();
  URL.revokeObjectURL(a.href);
};
</script>
</body>
</html>
"""


class Handler(BaseHTTPRequestHandler):
    def _send(self, code: int, body: bytes, content_type: str) -> None:
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _json(self, code: int, obj: dict) -> None:
        self._send(code, json.dumps(obj).encode(), "application/json")

    def do_GET(self) -> None:
        url = urllib.parse.urlparse(self.path)
        if url.path == "/":
            self._send(200, PAGE.encode(), "text/html; charset=utf-8")
        elif url.path == "/api/status":
            job_id = urllib.parse.parse_qs(url.query).get("id", [""])[0]
            with JOBS_LOCK:
                job = dict(JOBS.get(job_id) or {})
            if not job:
                self._json(404, {"error": "unknown job"})
            else:
                self._json(200, job)
        else:
            self._send(404, b"not found", "text/plain")

    def do_POST(self) -> None:
        url = urllib.parse.urlparse(self.path)
        if url.path != "/api/transcribe":
            self._send(404, b"not found", "text/plain")
            return
        params = urllib.parse.parse_qs(url.query)
        filename = params.get("filename", ["recording"])[0]
        language = params.get("language", [""])[0] or None
        model = params.get("model", ["medium"])[0]
        if model not in MODEL_URLS:
            self._json(400, {"error": f"unknown model {model!r}"})
            return
        length = int(self.headers.get("Content-Length") or 0)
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
            target=run_job, args=(job_id, audio_bytes, filename, language, model), daemon=True
        ).start()
        self._json(200, {"id": job_id})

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
