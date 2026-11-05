#!/bin/bash
# Builds the NPU kit: what the apps' Hexagon (Snapdragon NPU) support needs
# from Qualcomm's Hexagon SDK, which only runs on Linux. Run once per
# machine, and again when LLAMA_TAG or WHISPER_COMMIT changes; needs Docker.
#
# Per engine (llama.cpp for Gemma, whisper.cpp for Whisper; each has its own
# ggml, so its own NPU code), into $NPU_KIT (~/.cache/npu-kit):
#   <engine>/jniLibs/arm64-v8a/lib*-htp-v75|v79|v81.so  the code that runs on
#       the NPU, one per Hexagon generation (8 Gen 3, 8 Elite, 8 Elite Gen 5)
#   <engine>/sdk  the SDK headers the phone-side code is built with, the
#       interface stub the SDK's IDL compiler makes, and a hexagon_fun.cmake
#       standing in for the SDK's, so Gradle builds the rest on a Mac.
# Nothing of the SDK goes into the repository. Then build-speakers.sh: the
# speakers' part, from Qualcomm's QNN runtime instead.
set -euo pipefail
LLAMA_TAG=b11800
WHISPER_COMMIT=4da27c41cebadb3cbbcd2563e9c7cbc8d84bdcad
IMAGE=ghcr.io/snapdragon-toolchain/arm64-android:v0.7
ARCHS="v75 v79 v81"
KIT=${NPU_KIT:-$HOME/.cache/npu-kit}
HERE=$(cd "$(dirname "$0")" && pwd)
PATCHES=$HERE/../app/src/main/cpp/patches
WORK=$KIT/work
mkdir -p "$WORK"

fetch() {  # url dir
    [ -d "$2" ] && return
    curl -sfL "$1" -o "$2.tgz"
    mkdir -p "$2" && tar -xzf "$2.tgz" -C "$2" --strip-components=1 && rm "$2.tgz"
}
fetch "https://github.com/ggml-org/llama.cpp/archive/refs/tags/$LLAMA_TAG.tar.gz" "$WORK/llama-$LLAMA_TAG"
if [ ! -d "$WORK/whisper-$WHISPER_COMMIT" ]; then
    fetch "https://github.com/ggml-org/whisper.cpp/archive/$WHISPER_COMMIT.tar.gz" "$WORK/whisper-$WHISPER_COMMIT"
    (cd "$WORK/whisper-$WHISPER_COMMIT" && patch -p1 -s -i "$PATCHES/whisper-mixed-weights.patch" && patch -p1 -s -i "$PATCHES/whisper-npu.patch")
fi

docker run --rm --platform linux/amd64 -v "$KIT:/kit" "$IMAGE" bash -c "
set -euo pipefail
one() {  # engine source skel-prefix
    o=/kit/\$1
    if [ -f \$o/sdk/stub/htp_iface_stub.c ] && [ -f \$o/jniLibs/arm64-v8a/lib\$3-htp-v81.so ]; then echo \"\$1: built already\"; return; fi
    b=/tmp/build-\$1
    cmake -S /kit/work/\$2 -B \$b -G Ninja -DCMAKE_BUILD_TYPE=Release \
        -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 -DCMAKE_TOOLCHAIN_FILE=\$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake \
        -DHEXAGON_SDK_ROOT=\$HEXAGON_SDK_ROOT -DHEXAGON_TOOLS_ROOT=\$HEXAGON_TOOLS_ROOT -DPREBUILT_LIB_DIR=android_aarch64 \
        -DGGML_HEXAGON=ON -DGGML_OPENCL=OFF -DGGML_OPENMP=OFF -DBUILD_SHARED_LIBS=OFF \
        -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=OFF -DLLAMA_OPENSSL=OFF \
        -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_TESTS=OFF -DWHISPER_SDL2=OFF > /kit/\$1.log 2>&1
    cmake --build \$b --target htp_iface $(for a in $ARCHS; do printf 'htp-%s ' $a; done) >> /kit/\$1.log 2>&1
    rm -rf \$o; mkdir -p \$o/jniLibs/arm64-v8a \$o/sdk/stub \$o/sdk/build/cmake \$o/sdk/utils/examples
    cp \$b/ggml/src/ggml-hexagon/lib\$3-htp-v*.so \$o/jniLibs/arm64-v8a/
    cp \$b/ggml/src/ggml-hexagon/htp_iface_stub.c \$b/ggml/src/ggml-hexagon/htp_iface.h \$o/sdk/stub/
    cp -r \$HEXAGON_SDK_ROOT/incs \$o/sdk/
    # Not in the trimmed SDK of the image; an include path only.
    [ -d \$HEXAGON_SDK_ROOT/utils/examples ] && cp -r \$HEXAGON_SDK_ROOT/utils/examples/. \$o/sdk/utils/examples/ || true
}
one llama llama-$LLAMA_TAG ggml
one whisper whisper-$WHISPER_COMMIT whisper
"

for e in llama whisper; do
cat > "$KIT/$e/sdk/build/cmake/hexagon_fun.cmake" <<'CMAKE'
# Stands in for the Hexagon SDK's hexagon_fun.cmake (android/npu/build-kit.sh):
# what needs the SDK's own tools comes prebuilt in the NPU kit.
set(NPU_KIT_STUB "${CMAKE_CURRENT_LIST_DIR}/../../stub")
include(ExternalProject)
# The NPU-side libraries (skels, htp-v*): prebuilt, in ../../../jniLibs.
# Anything else (the app's own, e.g. FFmpeg): CMake's own.
function(ExternalProject_Add name)
    if (name MATCHES "^htp-v[0-9]+$")
        add_custom_target(${name})
    else()
        _ExternalProject_Add(${name} ${ARGN})
    endif()
endfunction()
# The interface stub the SDK's IDL compiler makes: prebuilt.
function(build_idl idl target)
    foreach(f htp_iface_stub.c htp_iface.h)
        configure_file(${NPU_KIT_STUB}/${f} ${CMAKE_CURRENT_BINARY_DIR}/${f} COPYONLY)
    endforeach()
endfunction()
CMAKE
echo '{}' > "$KIT/$e/sdk/hexagon_sdk.json"
done
echo "$LLAMA_TAG $WHISPER_COMMIT" > "$KIT/VERSION"
ls -la "$KIT"/*/jniLibs/arm64-v8a/

# The speakers' voiceprints on the NPU (Perfect Spouse): Qualcomm's QNN runtime.
NPU_KIT=$KIT "$HERE/build-speakers.sh"
