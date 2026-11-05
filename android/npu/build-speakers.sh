#!/bin/bash
# The NPU kit's speakers part: who-spoke-when's voiceprints on the Snapdragon
# NPU (qnn_voice.cpp), for Perfect Spouse. Run by build-kit.sh; needs Docker.
#
# Into $NPU_KIT/speakers:
#   <chip>/jniLibs/arm64-v8a/  Qualcomm's QNN runtime for that chip's NPU
#       generation: libQnnHtp.so, libQnnSystem.so, its stub and its NPU-side
#       skel (Maven Central's com.qualcomm.qti:qnn-runtime, made for apps)
#   <chip>/assets/speakers/voiceprint-<chip>.bin  the voiceprint model (3D-Speaker's
#       ERes2Net, as sherpa-onnx runs it) prepared ahead of time for that chip
#       with Qualcomm's desktop tools, so the phone needs no compiler (84MB);
#       and QNN_NOTICE.txt, the runtime's notices
#   include/QNN  the QNN headers qnn_voice.cpp is built with
#   sherpa/  sherpa-onnx's C API library patched to hand voiceprints to it
#       (../app/src/main/cpp/patches/sherpa-embedding-hook.patch), named
#       libsherpa-onnx-c-api-npu.so beside the .aar's, and its header
# Qualcomm's desktop tools (QAIRT, a public download of 1.5GB) run on Linux
# x86-64 only, so in Docker. Nothing of Qualcomm's goes into the repository.
set -euo pipefail
QAIRT=2.42.0.251225          # desktop tools: the runtime's own build
QNN_RUNTIME=2.42.0
SHERPA=1.13.8                # as the apps' sherpaVersion
ORT=1.28.2                   # sherpa-onnx 1.13.8's ONNX Runtime (the .aar's libonnxruntime.so)
EMBEDDING_URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx
# Chip (Build.SOC_MODEL), its number in QNN, its NPU generation (as Npu.CHIPS).
CHIPS="SM8650:57:v75 SM8750:69:v79 SM8850:87:v81"
# sherpa-onnx's fbank frames for 10 seconds, the longest stretch it gives one voiceprint.
FRAMES=1000
KIT=${NPU_KIT:-$HOME/.cache/npu-kit}
HERE=$(cd "$(dirname "$0")" && pwd)
APP=$HERE/../app
NDK=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/27.2.12479018}
WORK=$KIT/work
OUT=$KIT/speakers
mkdir -p "$WORK"

if [ -f "$OUT/VERSION" ] && [ "$(cat "$OUT/VERSION")" = "$QAIRT $QNN_RUNTIME $SHERPA $FRAMES" ]; then
    echo "speakers: built already"
    exit 0
fi

fetch() {  # url file
    [ -f "$2" ] && return
    curl -sfL "$1" -o "$2.part" && mv "$2.part" "$2"
}

# Qualcomm's desktop tools, and the image they run in.
Q=$WORK/qairt-$QAIRT
if [ ! -d "$Q" ]; then
    fetch "https://softwarecenter.qualcomm.com/api/download/software/sdks/Qualcomm_AI_Runtime_Community/All/$QAIRT/v$QAIRT.zip" "$WORK/qairt-$QAIRT.zip"
    mkdir -p "$Q.part" && unzip -q "$WORK/qairt-$QAIRT.zip" -d "$Q.part" && mv "$Q.part/qairt/$QAIRT" "$Q" && rm -rf "$Q.part" "$WORK/qairt-$QAIRT.zip"
fi
docker build -q --platform linux/amd64 -t "qairt-host:$QAIRT" -f "$HERE/qairt-host.Dockerfile" "$HERE" > /dev/null

# The voiceprint model, prepared per chip.
P=$WORK/speakers-prep
rm -rf "$P" && mkdir -p "$P/out"
fetch "$EMBEDDING_URL" "$WORK/embedding.onnx"
cp "$WORK/embedding.onnx" "$P/embedding.onnx"
for c in $CHIPS; do
    IFS=: read -r chip soc arch <<< "$c"
    # The whole of the chip's NPU memory (vtcm 0 = all of it, for that chip):
    # without it, 11 ms a voiceprint on the S25 Ultra instead of 7 (5.11.2026).
    echo "{\"graphs\": [{\"graph_names\": [\"voiceprint\"], \"fp16_relaxed_precision\": 1, \"vtcm_mb\": 0}], \"devices\": [{\"soc_model\": $soc, \"dsp_arch\": \"$arch\"}]}" > "$P/htp-$chip.json"
    echo "{\"backend_extensions\": {\"shared_library_path\": \"/qairt/lib/x86_64-linux-clang/libQnnHtpNetRunExtensions.so\", \"config_file_path\": \"/work/htp-$chip.json\"}}" > "$P/config-$chip.json"
done
docker run --rm --platform linux/amd64 -v "$Q:/qairt:ro" -v "$P:/work" "qairt-host:$QAIRT" bash -c "
set -euo pipefail
export QAIRT_SDK_ROOT=/qairt PATH=/qairt/bin/x86_64-linux-clang:\$PATH PYTHONPATH=/qairt/lib/python LD_LIBRARY_PATH=/qairt/lib/x86_64-linux-clang
cd /work
# The graph is named after the file.
qairt-converter -i embedding.onnx -s x 1,$FRAMES,80 --output_path voiceprint.dlc > convert.log 2>&1
for c in $CHIPS; do
    chip=\${c%%:*}
    qnn-context-binary-generator --backend /qairt/lib/x86_64-linux-clang/libQnnHtp.so \
        --model /qairt/lib/x86_64-linux-clang/libQnnModelDlc.so --dlc_path voiceprint.dlc \
        --config_file config-\$chip.json --binary_file \$chip --output_dir out > prepare-\$chip.log 2>&1
done
"

# Qualcomm's runtime for the phone, from Maven Central.
R=$WORK/qnn-runtime-$QNN_RUNTIME
if [ ! -d "$R" ]; then
    fetch "https://repo1.maven.org/maven2/com/qualcomm/qti/qnn-runtime/$QNN_RUNTIME/qnn-runtime-$QNN_RUNTIME.aar" "$R.aar"
    mkdir -p "$R.part" && unzip -q "$R.aar" -d "$R.part" && mv "$R.part" "$R" && rm "$R.aar"
fi

rm -rf "$OUT" && mkdir -p "$OUT/include"
for c in $CHIPS; do
    IFS=: read -r chip soc arch <<< "$c"
    V=V${arch#v}
    d=$OUT/$chip
    mkdir -p "$d/jniLibs/arm64-v8a" "$d/assets/speakers"
    for f in libQnnHtp.so libQnnSystem.so libQnnHtp${V}Stub.so libQnnHtp${V}Skel.so; do cp "$R/jni/arm64-v8a/$f" "$d/jniLibs/arm64-v8a/"; done
    # Named apart: Google Play's modules can't hold one path with different content.
    cp "$P/out/$chip.bin" "$d/assets/speakers/voiceprint-$chip.bin"
    cp "$R/NOTICE.txt" "$d/assets/speakers/QNN_NOTICE.txt"
done
cp -r "$Q/include/QNN" "$OUT/include/"

# sherpa-onnx's C API library with the hook, built against the ONNX Runtime
# the .aar ships (and the app with it).
S=$WORK/sherpa-onnx-$SHERPA
if [ ! -d "$S" ]; then
    fetch "https://github.com/k2-fsa/sherpa-onnx/archive/refs/tags/v$SHERPA.tar.gz" "$S.tgz"
    mkdir -p "$S" && tar -xzf "$S.tgz" -C "$S" --strip-components=1 && rm "$S.tgz"
    (cd "$S" && patch -p1 -s -i "$APP/src/main/cpp/patches/sherpa-embedding-hook.patch")
fi
H=$WORK/onnxruntime-$ORT
if [ ! -d "$H/include" ]; then
    mkdir -p "$H/include" "$H/lib"
    for f in onnxruntime_c_api.h onnxruntime_cxx_api.h onnxruntime_cxx_inline.h onnxruntime_float16.h \
             onnxruntime_run_options_config_keys.h onnxruntime_session_options_config_keys.h \
             onnxruntime_ep_c_api.h onnxruntime_env_config_keys.h onnxruntime_ep_device_ep_metadata_keys.h \
             onnxruntime_error_code.h onnxruntime_lite_custom_op.h; do
        fetch "https://raw.githubusercontent.com/microsoft/onnxruntime/v$ORT/include/onnxruntime/core/session/$f" "$H/include/$f"
    done
    unzip -q -j -o "$APP/libs/sherpa-onnx-$SHERPA.aar" jni/arm64-v8a/libonnxruntime.so -d "$H/lib"
fi
B=$WORK/sherpa-build
rm -rf "$B" && mkdir -p "$B"
SHERPA_ONNXRUNTIME_LIB_DIR=$H/lib SHERPA_ONNXRUNTIME_INCLUDE_DIR=$H/include cmake -S "$S" -B "$B" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-21 \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON -DSHERPA_ONNX_ENABLE_C_API=ON -DSHERPA_ONNX_ENABLE_JNI=OFF \
    -DSHERPA_ONNX_ENABLE_TTS=OFF -DSHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=ON -DSHERPA_ONNX_ENABLE_BINARY=OFF \
    -DSHERPA_ONNX_ENABLE_PYTHON=OFF -DSHERPA_ONNX_ENABLE_TESTS=OFF -DSHERPA_ONNX_ENABLE_CHECK=OFF \
    -DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF -DSHERPA_ONNX_ENABLE_WEBSOCKET=OFF -DSHERPA_ONNX_ENABLE_GPU=OFF > "$B.log" 2>&1
cmake --build "$B" --target sherpa-onnx-c-api -j 8 >> "$B.log" 2>&1
mkdir -p "$OUT/sherpa/jniLibs/arm64-v8a" "$OUT/sherpa/include/sherpa-onnx/c-api"
"$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip --strip-unneeded -o "$OUT/sherpa/jniLibs/arm64-v8a/libsherpa-onnx-c-api-npu.so" "$B/lib/libsherpa-onnx-c-api-npu.so"
cp "$S/sherpa-onnx/c-api/c-api.h" "$OUT/sherpa/include/sherpa-onnx/c-api/"

echo "$QAIRT $QNN_RUNTIME $SHERPA $FRAMES" > "$OUT/VERSION"
ls -la "$OUT"/*/jniLibs/arm64-v8a/ "$OUT"/*/assets/speakers/
