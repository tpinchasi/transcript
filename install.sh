#!/usr/bin/env bash
#
# One-command installer for the transcript app.
#
#   ./install.sh                 install/verify everything
#   ./install.sh --model small   also pre-download a whisper model
#   ./install.sh --start         launch the web UI when done
#
# Installs Homebrew packages the app needs (whisper-cpp, ffmpeg, and
# Python if macOS doesn't already have 3.9+), and fetches the prebuilt
# speaker-labelling engine. No pip — the app is stdlib-only, because
# corporate pip mirrors are often broken (see SETUP.md).

set -euo pipefail

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MODEL=""
START=0

usage() { sed -n '2,12p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit "${1:-0}"; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    --model) MODEL="${2:?--model needs a value (tiny|base|small|medium|large-v3)}"; shift 2 ;;
    --start) START=1; shift ;;
    -h|--help) usage ;;
    *) echo "Unknown option: $1"; usage 1 ;;
  esac
done

ok()   { printf '  \033[32m✓\033[0m %s\n' "$1"; }
info() { printf '  \033[36m→\033[0m %s\n' "$1"; }
die()  { printf '  \033[31m✗\033[0m %s\n' "$1" >&2; exit 1; }

echo "Checking prerequisites..."

# Homebrew isn't always on PATH (Cursor, GUI apps, non-login shells).
# scripts/env.sh finds it in the usual locations and prepends it to PATH.
# shellcheck source=scripts/env.sh
source "$REPO_DIR/scripts/env.sh"

# On Apple Silicon, insist on ARM Homebrew at /opt/homebrew. Intel-Homebrew
# binaries (/usr/local) run under Rosetta: much slower, CPU-only (no Metal).
NATIVE_BIN=""
if [[ "$(uname -sm)" == "Darwin arm64" ]]; then
  if [[ -x /opt/homebrew/bin/brew ]]; then
    NATIVE_BIN=/opt/homebrew/bin
  else
    info "Apple Silicon Mac without native Homebrew — whisper will run under Rosetta (slower, no GPU)."
    info "For Metal GPU support, install native Homebrew from https://brew.sh and re-run."
  fi
fi
[[ -n "$BREW" ]] || die "Homebrew not found. Install it first from https://brew.sh then re-run this script.
    (This app deliberately avoids pip — Homebrew is the only package manager it needs.)"
ok "Homebrew ($BREW)"

# 2. whisper-cpp + ffmpeg
for pkg in whisper-cpp ffmpeg; do
  bin="$pkg"; [[ "$pkg" == whisper-cpp ]] && bin="whisper-cli"
  if [[ -n "$NATIVE_BIN" && -x "$NATIVE_BIN/$bin" ]]; then
    ok "$bin ($NATIVE_BIN/$bin, ARM-native with Metal GPU)"
  elif [[ -z "$NATIVE_BIN" ]] && command -v "$bin" >/dev/null 2>&1; then
    ok "$bin ($(command -v "$bin"))"
  else
    info "installing $pkg via Homebrew..."
    "$BREW" install "$pkg"
    if [[ -n "$NATIVE_BIN" ]]; then
      [[ -x "$NATIVE_BIN/$bin" ]] || die "$bin missing after '$BREW install $pkg'. Try '$BREW doctor'."
    else
      command -v "$bin" >/dev/null 2>&1 || die "$bin still not on PATH after 'brew install $pkg'. Try 'brew doctor'."
    fi
    ok "$bin installed"
  fi
done

# 3. Python 3.9+ (macOS ships 3.9; the app supports it. Prefer Homebrew's
# python3 when it is on PATH so we are not stuck on Apple's stub forever.)
PYTHON="$(transcript_find_python || true)"
if [[ -z "$PYTHON" ]]; then
  info "Python 3.9+ not found — installing via Homebrew..."
  "$BREW" install python
  PYTHON="$(transcript_find_python || true)"
fi
[[ -n "$PYTHON" ]] || die "Python 3.9+ not found after '$BREW install python'. Try '$BREW doctor'."
ok "$("$PYTHON" --version 2>&1) ($PYTHON; no pip packages needed — stdlib only)"

# 4. Optional model pre-download (otherwise it happens on first transcription)
if [[ -n "$MODEL" ]]; then
  info "pre-downloading '$MODEL' model to ~/.cache/whisper-models/ ..."
  ( cd "$REPO_DIR/app" && "$PYTHON" -c "from transcribe import ensure_model; ensure_model('$MODEL')" ) \
    || die "model download failed"
  ok "model '$MODEL' ready"
else
  info "no model pre-downloaded — the first transcription downloads one automatically (medium ≈ 1.5GB)"
fi

# 5. Speaker-labelling engine (sherpa-onnx) + its models, ~50MB. Optional:
# if this fails, transcription still works and it's retried on first use.
info "fetching speaker-labelling engine and models (~50MB, one-time)..."
if ( cd "$REPO_DIR/app" && "$PYTHON" -c "from diarize import prepare; prepare()" ) >/dev/null; then
  ok "speaker labels ready (sherpa-onnx)"
else
  info "couldn't fetch the speaker-labelling engine now — it will be retried on first use"
fi

echo
echo "All set. Start it with:"
echo
echo "    ./start.sh                                        # web UI at http://localhost:8737"
echo "    python3 app/transcribe.py recording.m4a -l he     # or the CLI"
echo
echo "See INSTALL.md for full usage."

if [[ $START -eq 1 ]]; then
  exec "$REPO_DIR/start.sh"
fi
