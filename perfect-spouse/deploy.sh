#!/usr/bin/env bash
#
# Build Perfect Spouse (with the Hebrew speech model built in) and install it
# on the phone connected over USB.
#
#   ./deploy.sh              build + install
#   ./deploy.sh --no-build   install the last build
#
# Needs what Call Transcripts needs (see ../android/README.md): the Android
# SDK, USB debugging on the phone, and whisper-cpp from Homebrew (to make the
# phone-sized Hebrew model once). And Go, for the WhatsApp link (whatsapp/):
# brew install go.
#
# The app downloads its other models (4.8GB) by itself on first start. If
# they're on this Mac already, they're copied over USB instead, which is
# much faster; the app then finds them and skips the download.

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$ANDROID_HOME/platform-tools/adb"
PKG=io.github.tpinchasi.perfectspouse
MODELS="$HOME/.cache/whisper-models"
MODEL="$MODELS/ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin"
BUILD=1
[[ "${1:-}" == "--no-build" ]] && BUILD=0

ok()   { printf '  \033[32m✓\033[0m %s\n' "$1"; }
info() { printf '  \033[36m→\033[0m %s\n' "$1"; }
die()  { printf '  \033[31m✗\033[0m %s\n' "$1" >&2; exit 1; }

[[ -x "$ADB" ]] || die "Android SDK not found at $ANDROID_HOME (see ../android/README.md)"
[[ -f local.properties ]] || echo "sdk.dir=$ANDROID_HOME" > local.properties

# 1. Phone
phones=$("$ADB" devices | awk 'NR > 1 && $2 == "device" && $1 !~ /^emulator-/ {print $1}')
[[ -n "$phones" ]] || die "No phone found. Connect it by USB, enable USB debugging, and accept the prompt on the phone."
[[ $(wc -l <<< "$phones") -eq 1 ]] || die "More than one phone connected; unplug the others."
export ANDROID_SERIAL="$phones"
ok "phone: $("$ADB" shell getprop ro.product.model | tr -d '\r') (Android $("$ADB" shell getprop ro.build.version.release | tr -d '\r'))"

# 2. Hebrew speech model: the same one Call Transcripts builds in (its
# deploy.sh explains how it's made); made here once if it isn't yet.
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
  python3 ../android/tools/mix_model.py "$MODELS/ggml-ivrit-large-v3-turbo-q8_0.bin" \
    "$MODELS/ggml-ivrit-large-v3-turbo-q5_0.bin" "$MODEL" >/dev/null
fi
ok "Hebrew model ready"

# 3. Build + install
if [[ $BUILD -eq 1 ]]; then
  command -v go >/dev/null || [[ -x /opt/homebrew/bin/go ]] || die "Go not found (for the WhatsApp link): brew install go"
  info "building (the first build downloads dependencies and compiles the engine: a few minutes)..."
  ./gradlew assembleFullRelease --console=plain -q
fi
info "installing (the app is ~850MB with the built-in model)..."
"$ADB" install -r app/build/outputs/apk/full/release/app-full-release.apk >/dev/null
ok "app installed"

# 4. The summary model and its pictures part, if they're on this Mac.
copy_model() {  # <file on this Mac> <name in the app> <label>
  local src="$1" dest="/sdcard/Android/data/$PKG/files/models/$2"
  [[ -f "$src" ]] || { info "no $3 on this Mac — the app downloads it on first start"; return; }
  if [[ "$("$ADB" shell "stat -c %s '$dest' 2>/dev/null" | tr -d '\r' || true)" == "$(stat -f %z "$src")" ]]; then
    ok "$3 already on the phone"
  else
    info "copying $3 to the phone ($(( $(stat -f %z "$src") / 1048576 ))MB)..."
    "$ADB" shell mkdir -p "$(dirname "$dest")"
    "$ADB" push "$src" "$dest" >/dev/null
    ok "$3 copied"
  fi
}
# (The app deletes the files these replaced, Google's gemma-4-E4B_q4_0-it.gguf and
# gemma-4-E4B-it-mmproj.gguf, once it sees them.)
copy_model "$HOME/.cache/slm-models/gemma4-e4b-qat-ud-q4kxl.gguf" gemma-4-E4B-it-qat-UD-Q4_K_XL.gguf "summary model"
copy_model "$HOME/.cache/slm-models/gemma4-e4b-mmproj-q8_0.gguf" mmproj-gemma-4-E4B-it-Q8_0.gguf "pictures model"

"$ADB" shell am start -n "$PKG/.MainActivity" >/dev/null
echo
echo "Done — the app is open on the phone; it walks you through the rest."
