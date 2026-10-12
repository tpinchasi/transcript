import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// sherpa-onnx (speaker diarization) ships as a prebuilt .aar on GitHub
// releases rather than on Maven, and the diarization models as release
// assets — the same version and models the desktop app uses (see
// ../../app/diarize.py). They're downloaded once into libs/ and
// assets/diarization/ (both gitignored) before the first build.
val sherpaVersion = "1.13.8"
val sherpaReleases = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
val sherpaAar = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaVersion.aar")
val diarizationDir = layout.projectDirectory.dir("src/main/assets/diarization")

fun download(url: String, dest: File) {
    if (dest.exists()) return
    dest.parentFile.mkdirs()
    val part = File(dest.path + ".part")
    logger.lifecycle("Downloading $url")
    URL(url).openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
    part.renameTo(dest)
}

val fetchNativeDeps by tasks.registering {
    outputs.file(sherpaAar)
    outputs.dir(diarizationDir)
    doLast {
        download("$sherpaReleases/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar", sherpaAar.asFile)
        val dir = diarizationDir.asFile
        download(
            "$sherpaReleases/speaker-recongition-models/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx",
            File(dir, "embedding.onnx"),
        )
        val segmentation = File(dir, "segmentation.onnx")
        if (!segmentation.exists()) {
            val archive = File(temporaryDir, "segmentation.tar.bz2")
            download("$sherpaReleases/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2", archive)
            copy {
                from(tarTree(resources.bzip2(archive))) { include("**/model.onnx") }
                into(temporaryDir)
                eachFile { path = name }
                includeEmptyDirs = false
            }
            File(temporaryDir, "model.onnx").renameTo(segmentation)
        }
    }
}

// The Hebrew whisper model is built into the APK (~810MB) so the app works
// out of the box; the app streams it from the APK rather than unpacking it.
// deploy.sh creates it. Build with -PbundleModel=none to leave it out (the
// app then needs a model downloaded or imported in Settings).
val bundleModel = (findProperty("bundleModel") as String?)
    ?: "${System.getProperty("user.home")}/.cache/whisper-models/ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin"
val bundledModelDir = layout.buildDirectory.dir("bundledModel")
val prepareBundledModel by tasks.registering(Sync::class) {
    val model = file(bundleModel)
    if (bundleModel != "none" && !model.exists()) {
        logger.warn("Model $model not found: building without a built-in model (run deploy.sh to create it)")
    }
    from(if (bundleModel != "none" && model.exists()) listOf(model) else emptyList<File>())
    into(bundledModelDir.map { it.dir("models") })
}

tasks.named("preBuild") { dependsOn(fetchNativeDeps, prepareBundledModel) }

android {
    namespace = "io.github.tpinchasi.calltranscripts"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "io.github.tpinchasi.calltranscripts"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        // Every Galaxy phone from the last several years is arm64.
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += "-DANDROID_STL=c++_shared" }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sideloaded, not published: sign release builds with the debug key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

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
    buildFeatures { compose = true }
    androidResources { noCompress += listOf("onnx", "bin") }
    packaging {
        jniLibs {
            // whisper.cpp finds its CPU backends by scanning the app's native
            // library folder, so the libraries must be extracted on install.
            useLegacyPackaging = true
            // Both native modules ship the same NDK C++ runtime.
            pickFirsts += "**/libc++_shared.so"
            // The native code links sherpa-onnx's C API from its .aar, which
            // ships the library too.
            pickFirsts += listOf("**/libsherpa-onnx-c-api.so", "**/libonnxruntime.so")
        }
    }
    sourceSets["main"].assets.srcDir(bundledModelDir)
}

dependencies {
    implementation(project(":llama"))
    implementation(files(sherpaAar))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // Android's org.json is stubbed out in unit tests
}
