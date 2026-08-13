#!/usr/bin/env bash
#
# One-command installer for the transcript app.
#
#   ./install.sh                 install/verify everything
#   ./install.sh --model small   also pre-download a whisper model
#   ./install.sh --start         launch the web UI when done
#
# Installs nothing beyond the two Homebrew packages the app needs
# (whisper-cpp, ffmpeg). No pip — the app is stdlib-only by design,
# because corporate pip mirrors are often broken (see SETUP.md).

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

# 1. Homebrew — on Apple Silicon, insist on the ARM-native one at
# /opt/homebrew. Intel-Homebrew binaries (/usr/local) run under Rosetta:
# much slower, CPU-only (no Metal GPU support in whisper).
BREW="$(command -v brew || true)"
NATIVE_BIN=""
if [[ "$(uname -sm)" == "Darwin arm64" ]]; then
  if [[ -x /opt/homebrew/bin/brew ]]; then
    BREW=/opt/homebrew/bin/brew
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

# 3. Python 3.9+
command -v python3 >/dev/null 2>&1 || die "python3 not found. Install it with: brew install python3"
python3 -c 'import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)' \
  || die "Python 3.9+ required, found $(python3 --version 2>&1). Upgrade with: brew install python3"
ok "$(python3 --version) (no pip packages needed — stdlib only)"

# 4. Optional model pre-download (otherwise it happens on first transcription)
if [[ -n "$MODEL" ]]; then
  info "pre-downloading '$MODEL' model to ~/.cache/whisper-models/ ..."
  ( cd "$REPO_DIR/app" && python3 -c "from transcribe import ensure_model; ensure_model('$MODEL')" ) \
    || die "model download failed"
  ok "model '$MODEL' ready"
else
  info "no model pre-downloaded — the first transcription downloads one automatically (medium ≈ 1.5GB)"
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
