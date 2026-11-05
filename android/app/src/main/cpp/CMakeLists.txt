cmake_minimum_required(VERSION 3.24)
project(whisperjni CXX C)

# Builds whisper.cpp for the CPU, in one build per generation of ARM chip
# (GGML_CPU_ALL_VARIANTS); at runtime the newest one the phone supports is
# loaded (GGML_BACKEND_DL), e.g. one with int8 matrix instructions on a
# Snapdragon 8 Elite. GPU backends were tried and dropped: on a Galaxy S25
# Ultra (Adreno 830) Vulkan's quantized shaders don't compile, and OpenCL,
# once working, was slower overall than the CPU (fast encoder, but ~20x
# slower per-token decoding) and made the UI stutter.
#
# With the NPU kit (-DNPU_KIT; ../../../../npu/build-kit.sh), also the
# Snapdragon NPU's (Hexagon) backend, loaded the same way, for the encoder:
# a 4:40 call in 48s instead of 152s on the S25 Ultra, and the same words
# (4.11.2026).
include(FetchContent)

# Always optimise the native code, even in debug builds of the app:
# unoptimised whisper.cpp is 10x+ slower, which would make debug builds
# useless for judging speed.
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
# ggml's own thread pool; avoids shipping libomp.so.
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)

if (NPU_KIT AND IS_DIRECTORY "${NPU_KIT}/whisper/sdk")
    set(GGML_HEXAGON ON CACHE BOOL "" FORCE)
    set(HEXAGON_SDK_ROOT "${NPU_KIT}/whisper/sdk" CACHE PATH "" FORCE)
    set(HEXAGON_TOOLS_ROOT "${NPU_KIT}/whisper/sdk" CACHE PATH "" FORCE)
    message(STATUS "whisperjni: with the Hexagon NPU backend (${NPU_KIT})")
endif()

# whisper.cpp at 4da27c4 (3.11.2026, after v1.9.5: v1.9.5's NPU backend gave
# wrong encoder output), patched
# - to load mixed-precision models: Q8_0 encoder weights with Q5_0 decoder
#   weights is ~1.5x faster on phones with int8 matrix instructions than
#   either alone (see tools/mix_model.py);
# - for the NPU (patches/whisper-npu.patch): the encoder only (the decoder's
#   token at a time is faster on the CPU), its caches in host memory, and its
#   NPU-side libraries named apart from llama.cpp's.
FetchContent_Declare(
    whisper
    URL https://github.com/ggml-org/whisper.cpp/archive/4da27c41cebadb3cbbcd2563e9c7cbc8d84bdcad.tar.gz
    URL_HASH SHA256=ee5b1a46ae91753be6535904aece5be3226d8d8d2d4fa7316d2cb5ee8be0f6e5
    PATCH_COMMAND patch -p1 -i ${CMAKE_CURRENT_SOURCE_DIR}/patches/whisper-mixed-weights.patch
          COMMAND patch -p1 -i ${CMAKE_CURRENT_SOURCE_DIR}/patches/whisper-npu.patch
)
FetchContent_MakeAvailable(whisper)
if (TARGET ggml-hexagon)
    # Named so ggml's scan for backends (nativeLoadBackends) passes it by: it's
    # loaded only when the NPU is to be used (nativeLoadNpu).
    set_target_properties(ggml-hexagon PROPERTIES OUTPUT_NAME whisper-npu)
endif()

# FFmpeg's AAC decoder (only that: ~1.8MB, LGPL), for reading a call
# recording while it's still being written. Android's own decoder needs the
# MP4 index, which Samsung's recorder only writes at hang-up; FFmpeg's can
# walk the raw AAC frames without it. Built with FFmpeg's own configure.
include(ExternalProject)
set(FFMPEG_PREFIX ${CMAKE_BINARY_DIR}/ffmpeg)
set(FFMPEG_TARGET "--target=aarch64-linux-android${ANDROID_NATIVE_API_LEVEL}")
get_filename_component(NDK_BIN ${CMAKE_C_COMPILER} DIRECTORY)
ExternalProject_Add(
    ffmpeg_aac
    URL https://ffmpeg.org/releases/ffmpeg-7.1.1.tar.xz
    URL_HASH SHA256=733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1
    CONFIGURE_COMMAND <SOURCE_DIR>/configure
        --prefix=${FFMPEG_PREFIX} --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile
        --cc=${CMAKE_C_COMPILER} --extra-cflags=${FFMPEG_TARGET}\ -fPIC\ -O2 --extra-ldflags=${FFMPEG_TARGET}
        --sysroot=${CMAKE_SYSROOT}
        --ar=${NDK_BIN}/llvm-ar --nm=${NDK_BIN}/llvm-nm --ranlib=${NDK_BIN}/llvm-ranlib --strip=${NDK_BIN}/llvm-strip
        --disable-everything --enable-decoder=aac
        --disable-programs --disable-doc --disable-avdevice --disable-avformat --disable-swscale
        --disable-swresample --disable-avfilter --disable-network --disable-autodetect --disable-debug
        --enable-static --disable-shared --enable-pic
    BUILD_COMMAND make -j8
    INSTALL_COMMAND make install
    BUILD_BYPRODUCTS ${FFMPEG_PREFIX}/lib/libavcodec.a ${FFMPEG_PREFIX}/lib/libavutil.a
)

# Incremental decoding of a recording that's still being written. Uses
# FFmpeg's internal decoder interface (see aac_growing.c), so it's built
# against FFmpeg's source tree and generated config.h.
ExternalProject_Get_Property(ffmpeg_aac SOURCE_DIR BINARY_DIR)
add_library(aac_growing STATIC aac_growing.c)
add_dependencies(aac_growing ffmpeg_aac)
target_include_directories(aac_growing PRIVATE ${SOURCE_DIR} ${BINARY_DIR})

# sherpa-onnx's C API, for speaker identification straight from the audio
# file on disk (diarize_jni.cpp). The library is the one in the sherpa-onnx
# .aar the app already ships (fetched by build.gradle.kts — keep the version
# in step with sherpaVersion there); the header is from the same release.
set(SHERPA_VERSION 1.13.8)
set(SHERPA_DIR ${CMAKE_BINARY_DIR}/sherpa)
set(SHERPA_AAR ${CMAKE_CURRENT_SOURCE_DIR}/../../../libs/sherpa-onnx-${SHERPA_VERSION}.aar)
if(NOT EXISTS ${SHERPA_AAR})
    message(FATAL_ERROR "${SHERPA_AAR} is missing: build once more, or run ./gradlew fetchNativeDeps")
endif()
file(ARCHIVE_EXTRACT INPUT ${SHERPA_AAR} DESTINATION ${SHERPA_DIR}
    PATTERNS jni/${ANDROID_ABI}/libsherpa-onnx-c-api.so)
file(DOWNLOAD
    https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v${SHERPA_VERSION}/sherpa-onnx/c-api/c-api.h
    ${SHERPA_DIR}/include/sherpa-onnx/c-api/c-api.h
    EXPECTED_HASH SHA256=2a1b95084be8fd1deb3228fcad2fd3f7f0258b64582f7402281ec174c7b7f4ce)
add_library(sherpa_c_api SHARED IMPORTED)
set_target_properties(sherpa_c_api PROPERTIES
    IMPORTED_LOCATION ${SHERPA_DIR}/jni/${ANDROID_ABI}/libsherpa-onnx-c-api.so
    INTERFACE_INCLUDE_DIRECTORIES ${SHERPA_DIR}/include)

add_library(whisperjni SHARED whisper_jni.cpp diarize_jni.cpp)
target_compile_features(whisperjni PRIVATE cxx_std_17)
target_link_libraries(whisperjni PRIVATE whisper ggml aac_growing
    ${FFMPEG_PREFIX}/lib/libavcodec.a ${FFMPEG_PREFIX}/lib/libavutil.a m android log)
# Keep FFmpeg's symbols private to this library.
target_link_options(whisperjni PRIVATE -Wl,--exclude-libs,ALL)

# With the NPU kit's speakers part (../../../../npu/build-speakers.sh): the
# speakers' voiceprints on the Snapdragon NPU (qnn_voice.cpp, through
# Qualcomm's QNN runtime), handed over by sherpa-onnx's C API patched for it
# (libsherpa-onnx-c-api-npu.so, in place of the .aar's, which then goes
# unused). The app packages it and, per chip, the runtime and the model.
set(SPEAKERS_KIT "${NPU_KIT}/speakers")
if (NPU_KIT AND EXISTS "${SPEAKERS_KIT}/sherpa/jniLibs/${ANDROID_ABI}/libsherpa-onnx-c-api-npu.so")
    message(STATUS "whisperjni: with the speakers' voiceprints on the NPU (${SPEAKERS_KIT})")
    set_target_properties(sherpa_c_api PROPERTIES
        IMPORTED_LOCATION ${SPEAKERS_KIT}/sherpa/jniLibs/${ANDROID_ABI}/libsherpa-onnx-c-api-npu.so
        INTERFACE_INCLUDE_DIRECTORIES ${SPEAKERS_KIT}/sherpa/include)
    target_sources(whisperjni PRIVATE qnn_voice.cpp)
    target_include_directories(whisperjni PRIVATE ${SPEAKERS_KIT}/include/QNN)
    target_compile_definitions(whisperjni PRIVATE NPU_SPEAKERS=1)
endif()
target_link_libraries(whisperjni PRIVATE sherpa_c_api)
