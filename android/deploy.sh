#!/usr/bin/env bash
#
# Build the app (with the Hebrew whisper model built in) and install it on
# the phone connected over USB.
#
#   ./deploy.sh              build + install
#   ./deploy.sh --no-build   install the last build
#
# Needs: the Android SDK (see README.md), USB debugging on the phone, and
# whisper-cpp from Homebrew (for whisper-quantize, used once to make the
# phone-sized Hebrew model).

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"
PKG=io.github.tpinchasi.calltranscripts
MODELS="$HOME/.cache/whisper-models"
MODEL="$MODELS/ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin"
BUILD=1
[[ "${1:-}" == "--no-build" ]] && BUILD=0

ok()   { printf '  \033[32m✓\033[0m %s\n' "$1"; }
info() { printf '  \033[36m→\033[0m %s\n' "$1"; }
die()  { printf '  \033[31m✗\033[0m %s\n' "$1" >&2; exit 1; }

[[ -x "$ADB" ]] || die "Android SDK not found at $ANDROID_HOME (see README.md)"
[[ -f local.properties ]] || echo "sdk.dir=$ANDROID_HOME" > local.properties

# 1. Phone
phones=$("$ADB" devices | awk 'NR > 1 && $2 == "device" && $1 !~ /^emulator-/ {print $1}')
[[ -n "$phones" ]] || die "No phone found. Connect it by USB, enable USB debugging, and accept the prompt on the phone."
[[ $(wc -l <<< "$phones") -eq 1 ]] || die "More than one phone connected; unplug the others."
export ANDROID_SERIAL="$phones"
ok "phone: $("$ADB" shell getprop ro.product.model | tr -d '\r') (Android $("$ADB" shell getprop ro.build.version.release | tr -d '\r'))"

# 2. Hebrew model: ivrit.ai's large-v3-turbo, quantized two ways and mixed
# (Q8_0 encoder + Q5_0 decoder, ~810MB): fastest on phones with int8
# matrix instructions. Made once on this Mac; the build puts it in the APK.
if [[ ! -f "$MODEL" ]]; then
  quantize="$(command -v whisper-quantize || echo /opt/homebrew/bin/whisper-quantize)"
  [[ -x "$quantize" ]] || die "whisper-quantize not found: brew install whisper-cpp"
  mkdir -p "$MODELS"
  full="$MODELS/ggml-ivrit-large-v3-turbo.bin"
  if [[ ! -f "$full" ]]; then
    info "downloading ivrit.ai Hebrew model (1.6GB, one-time)..."
    curl -L --fail -o "$full.part" \
      https://huggingface.co/ivrit-ai/whisper-large-v3-turbo-ggml/resolve/main/ggml-model.bin
    mv "$full.part" "$full"
  fi
  for q in q8_0 q5_0; do
    [[ -f "$MODELS/ggml-ivrit-large-v3-turbo-$q.bin" ]] \
      || "$quantize" "$full" "$MODELS/ggml-ivrit-large-v3-turbo-$q.bin" $q >/dev/null
  done
  python3 tools/mix_model.py "$MODELS/ggml-ivrit-large-v3-turbo-q8_0.bin" \
    "$MODELS/ggml-ivrit-large-v3-turbo-q5_0.bin" "$MODEL" >/dev/null
fi
ok "Hebrew model ready"

# 3. Build + install
if [[ $BUILD -eq 1 ]]; then
  info "building (first build downloads dependencies and compiles whisper.cpp: a few minutes)..."
  ./gradlew assembleRelease --console=plain -q
fi
info "installing (the app is ~850MB with the built-in model)..."
"$ADB" install -r app/build/outputs/apk/release/app-release.apk >/dev/null
ok "app installed"

# 4. Summary model (Gemma 4 E4B, 4.9GB), if it's on this Mac — copying it
# over USB beats downloading it on the phone (Settings → Summaries).
GEMMA="$HOME/.cache/slm-models/gemma4-e4b-q4_0.gguf"
dest="/sdcard/Android/data/$PKG/files/models/gemma-4-E4B_q4_0-it.gguf"
if [[ -f "$GEMMA" ]]; then
  if [[ "$("$ADB" shell "stat -c %s '$dest' 2>/dev/null" | tr -d '\r' || true)" == "$(stat -f %z "$GEMMA")" ]]; then
    ok "summary model already on the phone"
  else
    info "copying summary model to the phone (4.9GB)..."
    "$ADB" shell mkdir -p "$(dirname "$dest")"
    "$ADB" push "$GEMMA" "$dest" >/dev/null
    ok "summary model copied"
  fi
else
  info "no summary model on this Mac — download it in the app (Settings → Summaries)"
fi

# 5. Gemma's vision part (~950MB, for pictures and documents in chats), likewise.
VISION="$HOME/.cache/slm-models/gemma4-e4b-mmproj.gguf"
vdest="/sdcard/Android/data/$PKG/files/models/gemma-4-E4B-it-mmproj.gguf"
if [[ -f "$VISION" ]]; then
  if [[ "$("$ADB" shell "stat -c %s '$vdest' 2>/dev/null" | tr -d '\r' || true)" == "$(stat -f %z "$VISION")" ]]; then
    ok "vision model already on the phone"
  else
    info "copying vision model to the phone (950MB)..."
    "$ADB" push "$VISION" "$vdest" >/dev/null
    ok "vision model copied"
  fi
fi

"$ADB" shell am start -n "$PKG/.MainActivity" >/dev/null
echo
echo "Done — the app is open on the phone. See README.md for the phone settings it needs."
