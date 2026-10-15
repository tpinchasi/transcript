#!/usr/bin/env bash
#
# Builds the WhatsApp link (whatsmeow, this folder) into an Android library
# for the app, with gomobile:  ./build.sh <out.aar>
#
# Gradle runs it (app/build.gradle.kts) with the Android SDK, NDK and JDK it
# uses. Needs Go: brew install go. gomobile's version is the one in go.mod.

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
export PATH="/opt/homebrew/bin:/usr/local/go/bin:/usr/local/bin:$PATH"
command -v go >/dev/null || { echo "Go not found (needed for the WhatsApp link): brew install go" >&2; exit 1; }

out="$1"
bin="$(dirname "$out")/bin"
mkdir -p "$bin"
GOBIN="$bin" go install golang.org/x/mobile/cmd/gomobile golang.org/x/mobile/cmd/gobind
export PATH="$bin:$PATH"

# arm64 only, like the rest of the app's native code; minSdk 29.
gomobile bind -target=android/arm64 -androidapi 29 -javapkg io.github.tpinchasi \
  -trimpath -ldflags="-s -w -extldflags=-Wl,-z,max-page-size=16384" -o "$out" .

# gomobile's R8 rules keep every class under -javapkg, which is the app's own
# package too: the whole app went unobfuscated (Play: "Obfuscation 0%"). Only
# the binding's classes need keeping: Go finds them by name.
rules="$(mktemp -d)"
printf '%s\n' '-keep class go.** { *; }' '-keep class io.github.tpinchasi.wa.** { *; }' > "$rules/proguard.txt"
aar="$(cd "$(dirname "$out")" && pwd)/$(basename "$out")"
(cd "$rules" && zip -q "$aar" proguard.txt)
rm -r "$rules"
