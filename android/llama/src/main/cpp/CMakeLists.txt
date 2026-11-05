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

# The Snapdragon NPU (Hexagon), when the NPU kit is there (../../../../npu/
# build-kit.sh, -DNPU_KIT from build.gradle.kts): ggml's Hexagon backend,
# built in like the rest. What it needs from Qualcomm's SDK, which only runs
# on Linux, comes from the kit; the NPU-side libraries are packaged from it
# too. Without the kit: the CPU only, as before. OpenCL (the GPU) stays out:
# on the S25 Ultra it was slower and made the screen stutter.
if (NPU_KIT AND IS_DIRECTORY "${NPU_KIT}/llama/sdk")
    set(GGML_HEXAGON ON CACHE BOOL "" FORCE)
    set(HEXAGON_SDK_ROOT "${NPU_KIT}/llama/sdk" CACHE PATH "" FORCE)
    set(HEXAGON_TOOLS_ROOT "${NPU_KIT}/llama/sdk" CACHE PATH "" FORCE)
    message(STATUS "llamajni: with the Hexagon NPU backend (${NPU_KIT})")
endif()

# b11800: the first tested with the NPU (4.11.2026), and the first with its
# power modes (GGML_HEXAGON_POWER_MODE, set in llama_jni.cpp).
FetchContent_Declare(
    llama
    URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/b11800.tar.gz
    URL_HASH SHA256=1e12ebaa1264bcbe65354bb49c4a8159c8930d24bdc68ce71a1a931aaef87a3a
)
FetchContent_MakeAvailable(llama)

add_library(llamajni SHARED llama_jni.cpp llama_core.cpp chat_tools.cpp)
target_compile_features(llamajni PRIVATE cxx_std_17)
target_link_libraries(llamajni PRIVATE llama llama-common mtmd android log)
target_link_options(llamajni PRIVATE -Wl,--exclude-libs,ALL)
