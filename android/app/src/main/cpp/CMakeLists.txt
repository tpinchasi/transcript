cmake_minimum_required(VERSION 3.24)
project(whisperjni CXX C)

# Builds whisper.cpp for the CPU only, in one build per generation of ARM
# chip (GGML_CPU_ALL_VARIANTS); at runtime the newest one the phone supports
# is loaded (GGML_BACKEND_DL), e.g. one with int8 matrix instructions on a
# Snapdragon 8 Elite. GPU backends were tried and dropped: on a Galaxy S25
# Ultra (Adreno 830) Vulkan's quantized shaders don't compile, and OpenCL,
# once working, was slower overall than the CPU (fast encoder, but ~20x
# slower per-token decoding) and made the UI stutter.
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

# whisper.cpp v1.9.4 (newer than the desktop app's 1.9.2 for its Android
# CPU variants), patched to load mixed-precision models: Q8_0 encoder
# weights with Q5_0 decoder weights is ~1.5x faster on phones with int8
# matrix instructions than either alone (see tools/mix_model.py).
FetchContent_Declare(
    whisper
    URL https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.4.tar.gz
    URL_HASH SHA256=57e280cee375ab02425b806ad5146b99f6eb9357e3c2b31357c8a6af2e2e44ae
    PATCH_COMMAND patch -p1 -i ${CMAKE_CURRENT_SOURCE_DIR}/patches/whisper-mixed-weights.patch
)
FetchContent_MakeAvailable(whisper)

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
target_link_libraries(whisperjni PRIVATE whisper ggml aac_growing sherpa_c_api
    ${FFMPEG_PREFIX}/lib/libavcodec.a ${FFMPEG_PREFIX}/lib/libavutil.a m android log)
# Keep FFmpeg's symbols private to this library.
target_link_options(whisperjni PRIVATE -Wl,--exclude-libs,ALL)
