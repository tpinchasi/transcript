plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// llama.cpp (on-device summaries with a small language model) lives in its
// own module so its native build is a separate CMake project: llama.cpp and
// whisper.cpp each bundle their own copy of ggml, and building both in one
// project would clash. Here it's linked statically into libllamajni.so with
// its symbols hidden, so the two copies never meet.
// The NPU kit (../npu/build-kit.sh): with it, the Snapdragon NPU's backend is
// built in and its NPU-side libraries packaged; without it, the CPU only.
val npuKit = (findProperty("npuKit") as String?)?.let(::File) ?: File(System.getProperty("user.home"), ".cache/npu-kit")
val npuLibs = npuKit.resolve("llama/jniLibs")
if (!npuLibs.isDirectory) logger.warn("llama: no NPU kit at $npuKit (run android/npu/build-kit.sh) — building for the CPU only")

android {
    namespace = "io.github.tpinchasi.calltranscripts.llama"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 29
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            // 16 KB pages (Android 15+ devices may use them; Google Play asks for it).
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
                if (npuLibs.isDirectory) arguments += "-DNPU_KIT=$npuKit"
            }
        }
    }

    if (npuLibs.isDirectory) sourceSets["main"].jniLibs.srcDir(npuLibs)

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.4"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
