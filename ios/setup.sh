#!/usr/bin/env bash
#
# One-time setup for the iPhone app: fetches the engines and models, then
# generates the Xcode project.
#
#   ./setup.sh                      (optionally DEVELOPMENT_TEAM=XXXXXXXXXX ./setup.sh)
#
# Needs Xcode (from the App Store), and Homebrew for xcodegen + cmake. The
# Hebrew model is made by the Android setup (../android/deploy.sh) or the
# desktop app; the speaker models by the desktop app (../install.sh).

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
for tool in xcodegen cmake wget; do command -v $tool >/dev/null || brew install $tool; done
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

# Models built into the app.
W=$HOME/.cache/whisper-models/ggml-ivrit-large-v3-turbo-q5_0.bin
[[ -f "$W" ]] || die "Hebrew model not found at $W (run ../android/deploy.sh once, which makes it)"
cp -n "$W" Models/ 2>/dev/null || true
D=$HOME/.cache/diarization-models
[[ -f "$D/pyannote-segmentation-3-0.onnx" ]] || die "speaker models not found in $D (run ../install.sh once)"
cp "$D/pyannote-segmentation-3-0.onnx" Models/segmentation.onnx
cp "$D/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx" Models/embedding.onnx
ok "models"

DEVELOPMENT_TEAM="${DEVELOPMENT_TEAM:-}" xcodegen generate --quiet
ok "CallTranscripts.xcodeproj generated"
echo
echo "Open CallTranscripts.xcodeproj in Xcode, pick your iPhone, and press Run."
echo "(First time: Xcode → Settings → Accounts → add your Apple ID; then in the"
echo " project's Signing & Capabilities, choose your team.)"
