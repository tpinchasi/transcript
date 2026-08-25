#!/usr/bin/env python3
"""
Offline audio transcription CLI, built on whisper.cpp.

Usage:
    python3 transcribe.py INPUT_AUDIO [-o OUTPUT.txt] [-l he] [-m medium]

Takes any audio/video file ffmpeg can read, converts it, splits it into
chunks, transcribes each chunk with whisper-cli, and writes a single
combined transcript file. See ../SETUP.md for installation instructions.
"""

from __future__ import annotations

import argparse
import platform
import shutil
import subprocess
import sys
import tempfile
import urllib.request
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


def ensure_model(model_name: str, progress=None) -> Path:
    """Download the model if needed. `progress`, if given, is called with a
    human-readable status string as the download advances (used by the web UI)."""
    if model_name not in MODEL_URLS:
        sys.exit(f"Unknown model '{model_name}'. Choose from: {', '.join(MODEL_URLS)}")
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    model_path = MODEL_DIR / f"ggml-{model_name}.bin"
    if model_path.exists() and model_path.stat().st_size > 0:
        return model_path
    print(f"Downloading {model_name} model (one-time, may take a while)...")
    url = MODEL_URLS[model_name]
    tmp_path = model_path.with_suffix(".bin.part")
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
                    f"Downloading {model_name} model (one-time): "
                    f"{done / 1048576:.0f} / {total / 1048576:.0f} MB"
                )
    if total and done < total:
        tmp_path.unlink(missing_ok=True)
        raise OSError(f"model download incomplete ({done} of {total} bytes)")
    tmp_path.rename(model_path)
    return model_path


def convert_to_wav(ffmpeg: str, input_path: Path, work_dir: Path) -> Path:
    wav_path = work_dir / "audio.wav"
    print("Converting audio to 16kHz mono WAV...")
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
    print(f"Splitting into {CHUNK_SECONDS // 60}-minute chunks...")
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


def transcribe_chunk(
    whisper_cli: str, model_path: Path, chunk_path: Path, language: str | None
) -> str:
    out_prefix = chunk_path.with_suffix("")
    cmd = [
        whisper_cli, "-m", str(model_path), "-f", str(chunk_path),
        "-otxt", "-of", str(out_prefix),
        "--entropy-thold", "2.4", "--no-timestamps",
    ]
    if language:
        cmd += ["-l", language]
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    txt_path = out_prefix.with_suffix(".txt")
    return txt_path.read_text(encoding="utf-8") if txt_path.exists() else ""


def transcribe(
    input_path: Path, output_path: Path, model_name: str, language: str | None
) -> None:
    whisper_cli = find_whisper_cli()
    ffmpeg = find_ffmpeg()
    model_path = ensure_model(model_name)

    with tempfile.TemporaryDirectory(prefix="transcribe_") as tmp:
        work_dir = Path(tmp)
        wav_path = convert_to_wav(ffmpeg, input_path, work_dir)
        chunks = split_into_chunks(ffmpeg, wav_path, work_dir)

        parts = []
        for i, chunk_path in enumerate(chunks, 1):
            print(f"Transcribing chunk {i}/{len(chunks)}...")
            parts.append(transcribe_chunk(whisper_cli, model_path, chunk_path, language))

    output_path.write_text("\n".join(parts), encoding="utf-8")
    print(f"Done. Transcript written to {output_path}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Transcribe an audio file offline using whisper.cpp.")
    parser.add_argument("input", type=Path, help="Path to the input audio/video file")
    parser.add_argument("-o", "--output", type=Path, default=None, help="Output .txt path (default: <input>.txt)")
    parser.add_argument("-l", "--language", default=None, help="Language code, e.g. 'he', 'en'. Omit to auto-detect.")
    parser.add_argument("-m", "--model", default="medium", choices=sorted(MODEL_URLS), help="Model size (default: medium)")
    args = parser.parse_args()

    if not args.input.exists():
        sys.exit(f"Input file not found: {args.input}")
    output_path = args.output or args.input.with_suffix(".txt")
    transcribe(args.input, output_path, args.model, args.language)


if __name__ == "__main__":
    main()
