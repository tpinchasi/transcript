#!/usr/bin/env python3
"""
Offline audio transcription CLI, built on whisper.cpp.

Usage:
    python3 transcribe.py INPUT_AUDIO [-o OUTPUT.txt] [-l he] [-m medium] [-s 2]

Takes any audio/video file ffmpeg can read, converts it, splits it into
chunks, transcribes each chunk with whisper-cli, and writes a combined
transcript: OUTPUT.txt for reading, plus OUTPUT.json with timestamped
segments (and speaker labels with -s) for the web UI's player view.
See ../INSTALL.md for installation instructions.
"""

from __future__ import annotations

import argparse
import json
import os
import platform
import shutil
import subprocess
import sys
import tempfile
import threading
import urllib.request
import wave
from pathlib import Path

MODEL_URLS = {
    "tiny": "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin",
    "base": "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin",
    "small": "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.bin",
    "medium": "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium.bin",
    "large-v3": "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3.bin",
}
MODEL_DIR = Path.home() / ".cache" / "whisper-models"
CHUNK_SECONDS = 300
# Windows installs drop portable binaries here (see install.ps1); on macOS
# the Homebrew binaries are found on PATH and this directory doesn't exist.
BIN_DIR = Path(__file__).resolve().parent.parent / "bin"


def _find_tool(name: str, local_dir: Path) -> str | None:
    # On Apple Silicon, prefer the ARM-native Homebrew binary even when an
    # Intel-Homebrew one (/usr/local, runs under Rosetta, CPU-only) comes
    # first on PATH — the native build is much faster and uses the GPU.
    extra_dirs = (
        Path("/opt/homebrew/bin"),
        Path("/usr/local/bin"),
        Path("/home/linuxbrew/.linuxbrew/bin"),
    )
    if sys.platform == "darwin" and platform.machine() == "arm64":
        native = Path("/opt/homebrew/bin") / name
        if native.is_file():
            return str(native)
    found = shutil.which(name)
    if found:
        return found
    for prefix in extra_dirs:
        candidate = prefix / name
        if candidate.is_file():
            return str(candidate)
    for candidate in (local_dir / f"{name}.exe", local_dir / name):
        if candidate.is_file():
            return str(candidate)
    return None


def find_whisper_cli() -> str:
    path = _find_tool("whisper-cli", BIN_DIR / "whisper")
    if not path:
        sys.exit(
            "whisper-cli not found. Install it first:\n"
            "  macOS:    ./install.sh   (or: brew install whisper-cpp)\n"
            "  Windows:  .\\install.bat\n"
            "See INSTALL.md for full instructions."
        )
    return path


def find_ffmpeg() -> str:
    path = _find_tool("ffmpeg", BIN_DIR / "ffmpeg")
    if not path:
        sys.exit(
            "ffmpeg not found. Install it first:\n"
            "  macOS:    ./install.sh   (or: brew install ffmpeg)\n"
            "  Windows:  .\\install.bat\n"
            "See INSTALL.md for full instructions."
        )
    return path


def download(url: str, dest: Path, label: str, progress=None) -> None:
    """Download url to dest via a .part file. `progress`, if given, is called
    with a human-readable status string as the download advances (used by
    the web UI)."""
    print(f"Downloading {label} (one-time, may take a while)...")
    tmp_path = dest.with_name(dest.name + ".part")
    # Read with an explicit socket timeout: a dropped connection then raises
    # instead of hanging the download forever mid-stream.
    with urllib.request.urlopen(url, timeout=60) as resp, open(tmp_path, "wb") as out:
        total = int(resp.headers.get("Content-Length") or 0)
        done = 0
        while chunk := resp.read(1024 * 256):
            out.write(chunk)
            done += len(chunk)
            if progress and total:
                progress(
                    f"Downloading {label} (one-time): "
                    f"{done / 1048576:.0f} / {total / 1048576:.0f} MB"
                )
    if total and done < total:
        tmp_path.unlink(missing_ok=True)
        raise OSError(f"{label} download incomplete ({done} of {total} bytes)")
    tmp_path.replace(dest)


def ensure_model(model_name: str, progress=None) -> Path:
    """Download the whisper model if needed (see download() for `progress`)."""
    if model_name not in MODEL_URLS:
        sys.exit(f"Unknown model '{model_name}'. Choose from: {', '.join(MODEL_URLS)}")
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    model_path = MODEL_DIR / f"ggml-{model_name}.bin"
    if model_path.exists() and model_path.stat().st_size > 0:
        return model_path
    download(MODEL_URLS[model_name], model_path, f"{model_name} model", progress)
    return model_path


def convert_to_wav(ffmpeg: str, input_path: Path, work_dir: Path) -> Path:
    wav_path = work_dir / "audio.wav"
    subprocess.run(
        [
            ffmpeg, "-y", "-i", str(input_path),
            "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le",
            str(wav_path),
        ],
        check=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    return wav_path


def split_into_chunks(ffmpeg: str, wav_path: Path, work_dir: Path) -> list[Path]:
    chunks_dir = work_dir / "chunks"
    chunks_dir.mkdir()
    subprocess.run(
        [
            ffmpeg, "-y", "-i", str(wav_path),
            "-f", "segment", "-segment_time", str(CHUNK_SECONDS), "-c", "copy",
            str(chunks_dir / "chunk_%03d.wav"),
        ],
        check=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    return sorted(chunks_dir.glob("chunk_*.wav"))


def wav_duration(wav_path: Path) -> float:
    with wave.open(str(wav_path)) as w:
        return w.getnframes() / w.getframerate()


def _parse_segment(seg: dict) -> dict:
    """whisper-cli -ojf segment -> {start, end, text, words}. `words` holds
    (start, end) per space-separated word of `text`, assembled from token
    timings; diarize.py uses it to split segments where speakers change."""
    words: list[list[float]] = []
    for tok in seg.get("tokens", []):
        text = tok.get("text", "")
        if text.startswith(("[_", "<|")):  # special tokens: [_BEG_], [_TT_42], ...
            continue
        start, end = tok["offsets"]["from"] / 1000, tok["offsets"]["to"] / 1000
        if text.startswith(" ") or not words:
            words.append([start, end])
        else:
            words[-1][1] = end
    return {
        "start": seg["offsets"]["from"] / 1000,
        "end": seg["offsets"]["to"] / 1000,
        "text": seg["text"].strip(),
        "words": words,
    }


def transcribe_chunk(
    whisper_cli: str, model_path: Path, chunk_path: Path, language: str | None
) -> list[dict]:
    """Transcribe one chunk; returns segments timed relative to the chunk."""
    out_prefix = chunk_path.with_suffix("")
    cmd = [
        whisper_cli, "-m", str(model_path), "-f", str(chunk_path),
        "-ojf", "-of", str(out_prefix),
        "--entropy-thold", "2.4",
    ]
    if language:
        cmd += ["-l", language]
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    json_path = out_prefix.with_suffix(".json")
    if not json_path.exists():
        return []
    # A token can hold half of a multi-byte (e.g. Hebrew) character, which
    # whisper.cpp writes out as invalid UTF-8. Only whole-segment texts are
    # displayed, so replacing those bytes is harmless.
    data = json.loads(json_path.read_bytes().decode("utf-8", errors="replace"))
    return [_parse_segment(s) for s in data.get("transcription", []) if s["text"].strip()]


def run_pipeline(
    input_path: Path,
    model_name: str,
    language: str | None,
    speakers: int = 0,
    progress=None,
    on_chunk=None,
) -> dict:
    """Transcribe input_path and return the result dict that write_outputs()
    saves. speakers: 0 = no speaker labels, N > 0 = exactly N speakers,
    -1 = auto-detect. `progress(msg)` gets stage and download updates
    (default: print stages only); `on_chunk(done,
    total, segments)` is called before the first chunk and after each one,
    with the segments so far (used by the web UI to stream text)."""
    report = progress or print
    whisper_cli = find_whisper_cli()
    ffmpeg = find_ffmpeg()
    report("Preparing model...")
    model_path = ensure_model(model_name, progress=progress)
    warning = None
    tools = None
    if speakers:
        from diarize import prepare  # lazy: diarize imports this module

        try:
            tools = prepare(progress)
        except Exception as e:
            warning = f"No speaker labels: {e}"

    with tempfile.TemporaryDirectory(prefix="transcribe_") as tmp:
        work_dir = Path(tmp)
        report("Converting audio to 16kHz mono WAV...")
        wav_path = convert_to_wav(ffmpeg, input_path, work_dir)
        duration = wav_duration(wav_path)

        # Diarization runs on the CPU while whisper uses the GPU, so start it
        # now and collect it after the last chunk.
        diar: dict = {}
        if tools:
            from diarize import diarize

            def run_diarization():
                try:
                    diar["turns"] = diarize(wav_path, speakers, tools)
                except Exception as e:
                    diar["error"] = e

            diar_thread = threading.Thread(target=run_diarization, daemon=True)
            diar_thread.start()

        report(f"Splitting into {CHUNK_SECONDS // 60}-minute chunks...")
        chunks = split_into_chunks(ffmpeg, wav_path, work_dir)
        segments: list[dict] = []
        offset = 0.0
        if on_chunk:
            on_chunk(0, len(chunks), segments)
        for i, chunk_path in enumerate(chunks, 1):
            report(f"Transcribing chunk {i}/{len(chunks)}...")
            for seg in transcribe_chunk(whisper_cli, model_path, chunk_path, language):
                seg["start"] += offset
                seg["end"] += offset
                seg["words"] = [[s + offset, e + offset] for s, e in seg["words"]]
                segments.append(seg)
            offset += wav_duration(chunk_path)
            if on_chunk:
                on_chunk(i, len(chunks), segments)

        if tools:
            report("Identifying speakers...")
            diar_thread.join()

    speaker_names: list[str] = []
    if diar.get("turns"):
        from diarize import assign_speakers

        segments, count = assign_speakers(segments, diar["turns"])
        speaker_names = [f"Speaker {i + 1}" for i in range(count)]
    elif "error" in diar:
        warning = f"No speaker labels: {diar['error']}"
    elif tools:
        warning = "No speaker labels: no speech detected"

    return {
        "language": language,
        "model": model_name,
        "duration": round(duration, 2),
        "speakers": speaker_names,
        "warning": warning,
        "segments": [
            {
                "start": round(s["start"], 2),
                "end": round(s["end"], 2),
                "text": s["text"],
                "speaker": s.get("speaker") if speaker_names else None,
            }
            for s in segments
        ],
    }


def format_time(sec: float) -> str:
    sec = int(sec)
    h, m, s = sec // 3600, sec // 60 % 60, sec % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m:02d}:{s:02d}"


def format_text(result: dict) -> str:
    """Readable transcript: one line per segment, or with speaker labels,
    one "[mm:ss] Name: ..." paragraph per speaker turn."""
    names = result["speakers"]
    if not names:
        return "\n".join(s["text"] for s in result["segments"])
    turns: list[str] = []
    prev = None
    for s in result["segments"]:
        if turns and s["speaker"] == prev:
            turns[-1] += " " + s["text"]
        else:
            turns.append(f"[{format_time(s['start'])}] {names[s['speaker']]}: {s['text']}")
        prev = s["speaker"]
    return "\n\n".join(turns)


def write_outputs(result: dict, txt_path: Path) -> Path:
    """Write the .txt transcript and its .json sidecar; returns the .json path."""
    txt_path.write_text(format_text(result) + "\n", encoding="utf-8")
    json_path = txt_path.with_suffix(".json")
    json_path.write_text(json.dumps(result, ensure_ascii=False, indent=1), encoding="utf-8")
    return json_path


def transcribe(
    input_path: Path, output_path: Path, model_name: str, language: str | None, speakers: int = 0
) -> None:
    result = run_pipeline(input_path, model_name, language, speakers)
    try:
        result["audio"] = os.path.relpath(input_path.resolve(), output_path.resolve().parent)
    except ValueError:  # different drive on Windows
        result["audio"] = str(input_path.resolve())
    json_path = write_outputs(result, output_path)
    if result["warning"]:
        print(f"Warning: {result['warning']}")
    print(f"Done. Transcript written to {output_path} (timestamps: {json_path.name})")


def parse_speakers(value: str) -> int:
    if value == "off":
        return 0
    if value == "auto":
        return -1
    if value.isdigit() and int(value) > 0:
        return int(value)
    raise argparse.ArgumentTypeError("use a number of speakers, 'auto' or 'off'")


def main() -> None:
    parser = argparse.ArgumentParser(description="Transcribe an audio file offline using whisper.cpp.")
    parser.add_argument("input", type=Path, help="Path to the input audio/video file")
    parser.add_argument("-o", "--output", type=Path, default=None, help="Output .txt path (default: <input>.txt)")
    parser.add_argument("-l", "--language", default=None, help="Language code, e.g. 'he', 'en'. Omit to auto-detect.")
    parser.add_argument("-m", "--model", default="medium", choices=sorted(MODEL_URLS), help="Model size (default: medium)")
    parser.add_argument(
        "-s", "--speakers", type=parse_speakers, default=0, metavar="N|auto|off",
        help="Label who is speaking: the number of speakers (2 for a phone call), 'auto' to detect it, or 'off' (default)",
    )
    args = parser.parse_args()

    if not args.input.exists():
        sys.exit(f"Input file not found: {args.input}")
    output_path = args.output or args.input.with_suffix(".txt")
    transcribe(args.input, output_path, args.model, args.language, args.speakers)


if __name__ == "__main__":
    main()
