#!/usr/bin/env bash
# Compile the iOS engine code for macOS and run it on a recording.
#   Tools/engine-test.sh AUDIO WHISPER_MODEL SEGMENTATION_ONNX EMBEDDING_ONNX [GEMMA_GGUF]
# Needs: Frameworks/ (setup.sh) and a macOS sherpa-onnx build (SHERPA_DIR).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
F=Frameworks/build-apple
SHERPA_DIR="${SHERPA_DIR:?point SHERPA_DIR at an unpacked sherpa-onnx osx-arm64 shared build}"
mkdir -p build
L=$F/llama.xcframework/macos-arm64_x86_64
# LlamaKit as its own module, like in the app (see LlamaKit/Llama.swift).
swiftc -O -target arm64-apple-macos14 -emit-library -emit-module -module-name LlamaKit \
  -F $L -framework llama -Xlinker -rpath -Xlinker "$PWD/$L" \
  -Xlinker -install_name -Xlinker @rpath/libLlamaKit.dylib \
  LlamaKit/Llama.swift -emit-module-path build/LlamaKit.swiftmodule -o build/libLlamaKit.dylib
swiftc -O -target arm64-apple-macos14 \
  -F $F/whisper.xcframework/macos-arm64_x86_64 -framework whisper \
  -I build -L build -lLlamaKit \
  -import-objc-header CallTranscripts/Engine/Bridging.h -I "$SHERPA_DIR/include" \
  -L "$SHERPA_DIR/lib" -lsherpa-onnx-c-api \
  -Xlinker -rpath -Xlinker "$PWD/$F/whisper.xcframework/macos-arm64_x86_64" \
  -Xlinker -rpath -Xlinker "$PWD/build" \
  -Xlinker -rpath -Xlinker "$SHERPA_DIR/lib" \
  CallTranscripts/Engine/*.swift Tools/EngineTest/main.swift -o build/engine-test
exec build/engine-test "$@"
