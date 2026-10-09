"""
Speaker labels ("who spoke when") for transcripts, via sherpa-onnx.

Uses sherpa-onnx's prebuilt offline speaker-diarization binary plus two
small ONNX models (pyannote segmentation + a speaker-embedding model).
Everything is downloaded on first use — the binary into ../bin/, the
models into ~/.cache/diarization-models/ — so, like the rest of the app,
there is nothing to pip install.

Diarization yields speaker turns (start, end, speaker). assign_speakers()
then labels each whisper segment, splitting a segment at the word where
the speaker changes when whisper ran two speakers' lines together.
"""

from __future__ import annotations

import os
import platform
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
from pathlib import Path

from transcribe import BIN_DIR, download

SHERPA_VERSION = "1.13.8"
_RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
# (sys.platform, platform.machine()) -> release build. The "no-tts" builds
# are the smallest that include the speaker-diarization binary.
_BUILDS = {
    ("darwin", "arm64"): "osx-arm64-shared-no-tts",
    ("darwin", "x86_64"): "osx-x64-shared-no-tts",
    ("win32", "AMD64"): "win-x64-shared-MT-Release-no-tts",
    ("linux", "x86_64"): "linux-x64-shared-no-tts",
}
SEGMENTATION_URL = f"{_RELEASES}/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2"
# Chosen by testing on a real Hebrew phone call: the VoxCeleb-trained
# eres2net separated the two callers cleanly, wespeaker's resnet34 merged
# them into one speaker.
EMBEDDING_URL = f"{_RELEASES}/speaker-recongition-models/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx"

SHERPA_DIR = BIN_DIR / f"sherpa-onnx-{SHERPA_VERSION}"
MODEL_DIR = Path.home() / ".cache" / "diarization-models"
EXE_NAME = "sherpa-onnx-offline-speaker-diarization"

# Clustering distance threshold when the number of speakers isn't given.
# Larger = fewer speakers. sherpa-onnx's default (0.5) splits narrowband
# phone audio into dozens of "speakers"; 1.15 found the right two on a
# test call. Passing an explicit speaker count is more reliable.
AUTO_THRESHOLD = 1.15


def _exe_path() -> Path:
    return SHERPA_DIR / "bin" / (EXE_NAME + (".exe" if sys.platform == "win32" else ""))


def _wanted_member(sub: str, name: str) -> bool:
    """Keep only the diarization binary and the shared libraries it loads."""
    if sub == "bin":
        return name.startswith(EXE_NAME) or name.endswith(".dll")
    if sub == "lib":
        return name.endswith((".dylib", ".dll")) or ".so" in name
    return False


def ensure_diarizer(progress=None) -> Path:
    """Return the diarization binary, downloading it on first use."""
    exe = _exe_path()
    if exe.is_file():
        return exe
    build = _BUILDS.get((sys.platform, platform.machine()))
    if not build:
        raise RuntimeError(
            f"speaker labels aren't available on this platform ({sys.platform} {platform.machine()})"
        )
    name = f"sherpa-onnx-v{SHERPA_VERSION}-{build}"
    staging = SHERPA_DIR.with_name(SHERPA_DIR.name + ".part")
    shutil.rmtree(staging, ignore_errors=True)
    with tempfile.TemporaryDirectory(prefix="sherpa_") as tmp:
        archive = Path(tmp) / f"{name}.tar.bz2"
        download(f"{_RELEASES}/v{SHERPA_VERSION}/{name}.tar.bz2", archive, "speaker-labelling engine", progress)
        if progress:
            progress("Unpacking speaker-labelling engine...")
        # Extract only what's needed, writing each file ourselves rather
        # than trusting archive paths.
        with tarfile.open(archive) as tar:
            for member in tar.getmembers():
                parts = Path(member.name).parts
                if len(parts) != 3 or not _wanted_member(parts[1], parts[2]):
                    continue
                dest = staging / parts[1] / parts[2]
                dest.parent.mkdir(parents=True, exist_ok=True)
                if member.issym() and "/" not in member.linkname:
                    dest.symlink_to(member.linkname)  # e.g. libonnxruntime.so -> .so.1.x
                elif member.isfile():
                    src = tar.extractfile(member)
                    dest.write_bytes(src.read() if src else b"")
                    dest.chmod(0o755)
    if not (staging / "bin" / exe.name).is_file():
        shutil.rmtree(staging, ignore_errors=True)
        raise RuntimeError(f"{EXE_NAME} not found in {name}.tar.bz2 (layout changed?)")
    shutil.rmtree(SHERPA_DIR, ignore_errors=True)
    staging.rename(SHERPA_DIR)
    return exe


def ensure_models(progress=None) -> tuple[Path, Path]:
    """Return (segmentation model, embedding model), downloading on first use."""
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    seg_path = MODEL_DIR / "pyannote-segmentation-3-0.onnx"
    if not seg_path.exists():
        with tempfile.TemporaryDirectory(prefix="diar_models_") as tmp:
            archive = Path(tmp) / "segmentation.tar.bz2"
            download(SEGMENTATION_URL, archive, "speaker segmentation model", progress)
            with tarfile.open(archive) as tar:
                member = next((m for m in tar.getmembers() if m.name.endswith("/model.onnx")), None)
                src = tar.extractfile(member) if member else None
                if not src:
                    raise RuntimeError("model.onnx not found in the segmentation model archive")
                part = seg_path.with_name(seg_path.name + ".part")
                part.write_bytes(src.read())
                part.replace(seg_path)
    emb_path = MODEL_DIR / EMBEDDING_URL.rsplit("/", 1)[1]
    if not emb_path.exists():
        download(EMBEDDING_URL, emb_path, "speaker embedding model", progress)
    return seg_path, emb_path


def prepare(progress=None) -> tuple[Path, Path, Path]:
    """Fetch everything diarization needs: (binary, segmentation, embedding)."""
    exe = ensure_diarizer(progress)
    return (exe, *ensure_models(progress))


def diarize(
    wav_path: Path, num_speakers: int, tools: tuple[Path, Path, Path]
) -> list[tuple[float, float, int]]:
    """Run diarization on a 16kHz mono WAV. num_speakers > 0 fixes the
    speaker count; anything else auto-detects it. Returns sorted
    (start_sec, end_sec, speaker_id) turns."""
    exe, seg_model, emb_model = tools
    threads = str(min(8, os.cpu_count() or 4))
    cmd = [
        str(exe),
        f"--segmentation.pyannote-model={seg_model}",
        f"--embedding.model={emb_model}",
        f"--segmentation.num-threads={threads}",
        f"--embedding.num-threads={threads}",
        f"--clustering.num-clusters={num_speakers}" if num_speakers > 0
        else f"--clustering.cluster-threshold={AUTO_THRESHOLD}",
        str(wav_path),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        tail = "\n".join(proc.stderr.strip().splitlines()[-3:])
        raise RuntimeError(f"speaker diarization failed: {tail}")
    turns = []
    for line in proc.stdout.splitlines():
        m = re.match(r"\s*([\d.]+)\s+--\s+([\d.]+)\s+speaker_(\d+)", line)
        if m:
            turns.append((float(m[1]), float(m[2]), int(m[3])))
    return sorted(turns)


def _speaker_at(turns, start: float, end: float) -> int:
    """Speaker of the turn overlapping [start, end] the most. For a span no
    turn overlaps, "overlap" is minus the gap, so the nearest turn wins."""
    return max(turns, key=lambda t: min(end, t[1]) - max(start, t[0]))[2]


# A run of words is only split off as a different speaker when it is at
# least this long. whisper.cpp's word timings can be ~1s off, so shorter
# runs are mostly timing noise rather than real speaker changes.
MIN_RUN_WORDS = 3
MIN_RUN_SECONDS = 1.5


def _runs(labels: list[int], times) -> list[tuple[int, int]]:
    """Split word indices into (i, j) runs of one speaker, folding runs
    shorter than MIN_RUN_* into a neighbouring run."""
    runs = []
    i = 0
    while i < len(labels):
        j = i
        while j < len(labels) and labels[j] == labels[i]:
            j += 1
        runs.append([i, j])
        i = j

    def short(r):
        return r[1] - r[0] < MIN_RUN_WORDS or times[r[1] - 1][1] - times[r[0]][0] < MIN_RUN_SECONDS

    while len(runs) > 1:
        k = next((k for k, r in enumerate(runs) if short(r)), None)
        if k is None:
            break
        # Fold into the previous run (or the next one at the start).
        if k > 0:
            runs[k - 1][1] = runs[k][1]
        else:
            runs[1][0] = runs[0][0]
        del runs[k]
    return [(i, j) for i, j in runs]


def _split_segment(seg: dict, turns) -> list[dict]:
    words = seg["text"].split()
    times = seg.get("words") or []
    if not words or len(words) != len(times):
        # Can't line words up with their timings: label the segment whole.
        return [{"start": seg["start"], "end": seg["end"], "text": seg["text"],
                 "speaker": _speaker_at(turns, seg["start"], seg["end"])}]
    # whisper often marks a speaker change inside a segment with a lone
    # "-"; split there first, then wherever a sustained run of words
    # belongs to another speaker.
    pieces = []
    i = 0
    for j in [k for k, w in enumerate(words) if w == "-"] + [len(words)]:
        if j > i:
            labels = [_speaker_at(turns, s, e) for s, e in times[i:j]]
            pieces += [(i + a, i + b) for a, b in _runs(labels, times[i:j])]
        i = j + 1
    out: list[dict] = []
    for i, j in pieces:
        start = seg["start"] if i == 0 else times[i][0]
        end = seg["end"] if j == len(words) else times[j - 1][1]
        # Label the piece by its whole span, which tolerates timing jitter
        # better than its individual words do.
        speaker = _speaker_at(turns, start, end)
        if out and out[-1]["speaker"] == speaker:
            out[-1]["end"] = end
            out[-1]["text"] += " " + " ".join(words[i:j])
        else:
            out.append({"start": start, "end": end, "text": " ".join(words[i:j]), "speaker": speaker})
    return out


def assign_speakers(segments: list[dict], turns) -> tuple[list[dict], int]:
    """Label whisper segments with speakers from diarization turns.
    Returns (segments, speaker count), with speakers numbered 0, 1, ... in
    order of first appearance."""
    out = []
    for seg in segments:
        # Only turns near this segment can win; keeps long calls fast.
        near = [t for t in turns if t[0] <= seg["end"] + 10 and t[1] >= seg["start"] - 10] or turns
        out.extend(_split_segment(seg, near))
    order: dict[int, int] = {}
    for seg in out:
        seg["speaker"] = order.setdefault(seg["speaker"], len(order))
    return out, len(order)
