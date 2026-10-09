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

add_library(whisperjni SHARED whisper_jni.cpp)
target_compile_features(whisperjni PRIVATE cxx_std_17)
target_link_libraries(whisperjni PRIVATE whisper ggml android log)
