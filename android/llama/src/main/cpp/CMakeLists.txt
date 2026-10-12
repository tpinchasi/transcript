cmake_minimum_required(VERSION 3.24)
project(llamajni C CXX)

include(FetchContent)

# Optimise even in debug builds of the app (see the app's CMakeLists.txt).
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

# Everything static and hidden inside libllamajni.so, so this copy of ggml
# can't collide with whisper.cpp's (shared libggml*.so in the app module).
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)

set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)  # chat templates
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)    # reading pictures (Gemma's vision part)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
# Baseline: ARMv8.2 with dot-product + fp16 (every Galaxy since the S10).
# KleidiAI adds kernels chosen at runtime, e.g. int8 matrix instructions on
# newer chips — the same setup as llama.cpp's own Android example.
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)

# Same llama.cpp build that was tested with Gemma 4 E2B on the Mac.
FetchContent_Declare(
    llama
    URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/b11429.tar.gz
    URL_HASH SHA256=0487b2e58d0f87c50def234ebda5dd8c1ab6c7afbc440ebef0080203110db6d7
)
FetchContent_MakeAvailable(llama)

add_library(llamajni SHARED llama_jni.cpp)
target_compile_features(llamajni PRIVATE cxx_std_17)
target_link_libraries(llamajni PRIVATE llama llama-common mtmd android log)
target_link_options(llamajni PRIVATE -Wl,--exclude-libs,ALL)
