#!/usr/bin/env bash
#
# One-time setup for the iPhone app: fetches the engines and models, then
# generates the Xcode project.
#
#   ./setup.sh
#
# Options (environment variables):
#   BUNDLE_ID=com.yourname.calltranscripts   app identifier; must be unique per
#                                            Apple ID, so change it if you sign
#                                            with your own (default below)
#   DEVELOPMENT_TEAM=XXXXXXXXXX              your Apple team ID (or pick it in Xcode)
#   MEMORY_ENTITLEMENT=0                     leave out the "increased memory limit"
#                                            entitlement, if your Apple ID can't sign it
#
# Needs Xcode (from the App Store) and Homebrew. Everything else (tools,
# engines, models) is fetched or built here; the first run takes 30-60 min.

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

ok()   { printf '  \033[32m✓\033[0m %s\n' "$1"; }
info() { printf '  \033[36m→\033[0m %s\n' "$1"; }
die()  { printf '  \033[31m✗\033[0m %s\n' "$1" >&2; exit 1; }

# Use Xcode even if the system default is still the command-line tools.
if ! xcodebuild -version >/dev/null 2>&1 && [[ -d /Applications/Xcode.app ]]; then
  export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
fi
xcodebuild -version >/dev/null 2>&1 || die "Xcode is needed: install it from the App Store, open it once, then re-run."
command -v brew >/dev/null || die "Homebrew is needed: see https://brew.sh"
for tool in xcodegen cmake wget whisper-cpp; do
  bin=$tool; [[ $tool == whisper-cpp ]] && bin=whisper-quantize
  command -v $bin >/dev/null || brew install $tool
done
mkdir -p Frameworks Models

# whisper.cpp (speech): the official prebuilt framework, same version as the
# Android app (b5130 = v1.9.4).
fetch() {  # url sha256 dest
  [[ -d "$3" ]] && return
  info "downloading $(basename "$1")..."
  curl -sSL --fail -o tmp.zip "$1"
  echo "$2  tmp.zip" | shasum -a 256 -c - >/dev/null || die "checksum mismatch for $1"
  unzip -q -o tmp.zip -d Frameworks && rm tmp.zip
}
fetch https://github.com/ggml-org/whisper.cpp/releases/download/b5130/whisper-b5130-xcframework.zip \
  033a43b0174e8cf9b366f72e4a428cdcf126f93ad1c87d3fa119a96bed6f231a Frameworks/build-apple/whisper.xcframework
ok "whisper.cpp framework"

# llama.cpp (summaries): built from source, because the prebuilt framework
# has no iPhone Simulator slice. Same version as the Android app.
if [[ ! -f Frameworks/build-apple/llama.xcframework/Info.plist ]] || ! grep -q simulator Frameworks/build-apple/llama.xcframework/Info.plist; then
  info "building llama.cpp for iPhone, Simulator and Mac (~10 minutes, once)..."
  rm -rf build/llama && mkdir -p build/llama
  curl -sSL --fail -o build/llama.tgz https://github.com/ggml-org/llama.cpp/archive/refs/tags/b11429.tar.gz
  echo "0487b2e58d0f87c50def234ebda5dd8c1ab6c7afbc440ebef0080203110db6d7  build/llama.tgz" | shasum -a 256 -c - >/dev/null || die "llama.cpp checksum mismatch"
  tar xzf build/llama.tgz -C build/llama
  ( cd build/llama/llama.cpp-b11429 && ./build-xcframework.sh ios-device ios-sim macos >../build.log 2>&1 ) || die "llama.cpp build failed (see build/llama/build.log)"
  rm -rf Frameworks/build-apple/llama.xcframework
  cp -R build/llama/llama.cpp-b11429/build-apple/llama.xcframework Frameworks/build-apple/
fi
ok "llama.cpp framework"

# sherpa-onnx (speaker identification) has no prebuilt iOS framework: build
# it with its own build-ios.sh (also fetches onnxruntime for iOS).
if [[ ! -d Frameworks/sherpa-onnx.xcframework ]]; then
  info "building sherpa-onnx for iOS (10-20 minutes, once)..."
  rm -rf build/sherpa && mkdir -p build/sherpa
  curl -sSL --fail https://github.com/k2-fsa/sherpa-onnx/archive/refs/tags/v1.13.8.tar.gz | tar xz -C build/sherpa
  ( cd build/sherpa/sherpa-onnx-1.13.8 && ./build-ios.sh >../build.log 2>&1 ) || die "sherpa-onnx build failed (see build/sherpa/build.log)"
  B=build/sherpa/sherpa-onnx-1.13.8/build-ios
  cp -R "$B/sherpa-onnx.xcframework" Frameworks/
  cp -RL "$B/ios-onnxruntime/onnxruntime.xcframework" Frameworks/   # -L: it's a symlink there
  mkdir -p Frameworks/sherpa-include/sherpa-onnx/c-api
  cp build/sherpa/sherpa-onnx-1.13.8/sherpa-onnx/c-api/c-api.h Frameworks/sherpa-include/sherpa-onnx/c-api/
fi
ok "sherpa-onnx framework"

# Models built into the app. The Hebrew one is ivrit.ai's large-v3-turbo,
# quantized to q5_0 (~550MB); shared with the Android and desktop setups.
MODELS=$HOME/.cache/whisper-models
W=$MODELS/ggml-ivrit-large-v3-turbo-q5_0.bin
if [[ ! -f "$W" ]]; then
  mkdir -p "$MODELS"
  full=$MODELS/ggml-ivrit-large-v3-turbo.bin
  if [[ ! -f "$full" ]]; then
    info "downloading ivrit.ai Hebrew model (1.6GB, once)..."
    curl -L --fail -o "$full.part" https://huggingface.co/ivrit-ai/whisper-large-v3-turbo-ggml/resolve/main/ggml-model.bin
    mv "$full.part" "$full"
  fi
  whisper-quantize "$full" "$W" q5_0 >/dev/null
fi
cp -n "$W" Models/ 2>/dev/null || true
# Speaker models: fetched by the desktop app's diarize.py (same versions).
D=$HOME/.cache/diarization-models
if [[ ! -f "$D/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx" ]]; then
  info "downloading speaker models (35MB, once)..."
  ( cd ../app && python3 -c "from diarize import ensure_models; ensure_models()" >/dev/null )
fi
cp "$D/pyannote-segmentation-3-0.onnx" Models/segmentation.onnx
cp "$D/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx" Models/embedding.onnx
ok "models"

BUNDLE_ID="${BUNDLE_ID:-io.github.tpinchasi.calltranscripts}" DEVELOPMENT_TEAM="${DEVELOPMENT_TEAM:-}" \
  xcodegen generate --quiet
if [[ "${MEMORY_ENTITLEMENT:-1}" == 0 ]]; then
  /usr/libexec/PlistBuddy -c "Delete :com.apple.developer.kernel.increased-memory-limit" \
    CallTranscripts/CallTranscripts.entitlements >/dev/null 2>&1 || true
fi
ok "CallTranscripts.xcodeproj generated"
echo
echo "Open CallTranscripts.xcodeproj in Xcode, pick your iPhone, and press Run."
echo "(First time: Xcode → Settings → Accounts → add your Apple ID; then in the"
echo " project's Signing & Capabilities, choose your team.)"
