import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The engine is the Call Transcripts app's (../android): its native code
// (whisper.cpp, FFmpeg's AAC decoder, sherpa-onnx; ../android/app/src/main/cpp)
// is built from there, unchanged. Its CMakeLists.txt reads the sherpa-onnx
// .aar from ../android/app/libs/, so that's where it's downloaded, shared by
// both apps; the diarization models go into this app's assets (gitignored).
val engineDir = rootProject.projectDir.resolve("../android/app").normalize()
// The NPU kit (../android/npu/build-kit.sh): with it, whisper.cpp's and
// llama.cpp's Snapdragon NPU backends are built in (Npu.kt), and the
// speakers' voiceprints go to the NPU (Diarization.kt: sherpa-onnx's C API
// patched for it here, Qualcomm's runtime in a module per chip, ../speakers);
// without it, a release isn't built, so one never goes out without them by
// mistake.
val npuKit = (findProperty("npuKit") as String?)?.let(::File) ?: File(System.getProperty("user.home"), ".cache/npu-kit")
val npuLibs = npuKit.resolve("whisper/jniLibs")
// As the engine's CMakeLists.txt decides (NPU_SPEAKERS).
val speakersLibs = npuKit.resolve("speakers/sherpa/jniLibs").takeIf { npuLibs.isDirectory && it.isDirectory }
val sherpaVersion = "1.13.8"
val sherpaReleases = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
val sherpaAar = engineDir.resolve("libs/sherpa-onnx-$sherpaVersion.aar")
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
        download("$sherpaReleases/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar", sherpaAar)
        val dir = diarizationDir.asFile
        // The Call Transcripts app's copies, if it was built here; else download.
        for (name in listOf("embedding.onnx", "segmentation.onnx")) {
            val theirs = engineDir.resolve("src/main/assets/diarization/$name")
            if (theirs.exists() && !File(dir, name).exists()) theirs.copyTo(File(dir, name))
        }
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

// The Hebrew whisper model (~810MB) is made on the Mac (deploy.sh). The
// full flavor has it built into the APK, as in Call Transcripts. The Google
// Play version downloads it on first start, with the summary and pictures
// models (Models.speechModel: the app's own Hugging Face repo); until
// 22.10.2026 it came in an install-time asset pack, 810MB more in every
// download from Play.
val bundleModel = (findProperty("bundleModel") as String?)
    ?: "${System.getProperty("user.home")}/.cache/whisper-models/ggml-ivrit-large-v3-turbo-q8enc-q5dec.bin"
val bundledModelDir = layout.buildDirectory.dir("bundledModel")
val prepareBundledModel by tasks.registering(Sync::class) {
    val model = file(bundleModel)
    if (bundleModel != "none" && !model.exists()) {
        logger.warn("Model $model not found: building without the built-in model (run deploy.sh to create it)")
    }
    from(if (bundleModel != "none" && model.exists()) listOf(model) else emptyList<File>())
    into(bundledModelDir.map { it.dir("models") })
}

// WhatsApp as a linked device (WhatsAppLink.kt): whatsmeow, in Go
// (../whatsapp), bound for Android with gomobile by its build.sh. Needs Go
// (brew install go); gomobile's version is pinned in its go.mod.
val whatsappDir = rootProject.projectDir.resolve("whatsapp")
val whatsappAar = layout.buildDirectory.file("whatsapp/whatsapp.aar")
val buildWhatsApp by tasks.registering(Exec::class) {
    inputs.files(fileTree(whatsappDir) { include("*.go", "go.mod", "go.sum", "build.sh") })
    outputs.file(whatsappAar)
    executable = whatsappDir.resolve("build.sh").path
    args(whatsappAar.get().asFile.path)
    environment("ANDROID_HOME", android.sdkDirectory.path)
    environment("ANDROID_NDK_HOME", android.ndkDirectory.path)
    environment("JAVA_HOME", System.getProperty("java.home"))
}


tasks.named("preBuild") { dependsOn(fetchNativeDeps, prepareBundledModel, buildWhatsApp) }

// A release has the NPU's backends (npuKit above).
val checkNpuKit by tasks.registering {
    doLast {
        check(npuLibs.isDirectory && npuKit.resolve("llama/jniLibs").isDirectory && speakersLibs != null) {
            "No NPU kit at $npuKit: run ../android/npu/build-kit.sh (or -PnpuKit=…)"
        }
    }
}
tasks.matching { n -> listOf("bundle", "assemble", "package").any { n.name.startsWith(it) } && n.name.endsWith("Release") }.configureEach { dependsOn(checkNpuKit) }

android {
    namespace = "io.github.tpinchasi.perfectspouse"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "io.github.tpinchasi.perfectspouse"
        minSdk = 29
        targetSdk = 36
        versionCode = 64
        versionName = "0.9.55"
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
    speakersLibs?.let { sourceSets["main"].jniLibs.srcDir(it) }
    dynamicFeatures += setOf(":speakers_sm8650", ":speakers_sm8750", ":speakers_sm8850")
    // Google Play's device groups, one per chip: each chip's speakers' module goes only to it.
    bundle {
        deviceTargetingConfig = file("device_targeting_config.xml")
        deviceGroup {
            enableSplit = true
            defaultGroup = "other"
        }
    }

    // Google Play's upload key, if set up (PLAY.md): perfectSpouseUpload* in
    // ~/.gradle/gradle.properties, never in the repo.
    val upload = providers.gradleProperty("perfectSpouseUploadStore").orNull?.let { store ->
        signingConfigs.create("upload") {
            storeFile = file(store)
            storePassword = providers.gradleProperty("perfectSpouseUploadPassword").get()
            keyAlias = providers.gradleProperty("perfectSpouseUploadAlias").get()
            keyPassword = providers.gradleProperty("perfectSpouseUploadPassword").get()
        }
    }

    // full: sideloaded (deploy.sh), everything, signed with the debug key.
    // play: for Google Play, without what its policies don't allow this app
    // (reading the SMS inbox, "All files access": a folder is picked instead,
    // exact alarms without asking), signed with the upload key.
    flavorDimensions += "store"
    productFlavors {
        create("full") {
            buildConfigField("boolean", "PLAY", "false")
            signingConfig = signingConfigs.getByName("debug")
        }
        create("play") {
            buildConfigField("boolean", "PLAY", "true")
            signingConfig = upload ?: signingConfigs.getByName("debug")
        }
    }

    buildTypes {
        release {
            // R8: smaller, and obfuscated, as Google Play asks (app/proguard-rules.pro).
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // -Pdebuggable: the app's files can be read over USB (run-as), to debug.
            isDebuggable = providers.gradleProperty("debuggable").isPresent
        }
    }

    externalNativeBuild {
        cmake {
            path = engineDir.resolve("src/main/cpp/CMakeLists.txt")
            version = "3.31.4"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources { noCompress += listOf("onnx", "bin") }
    packaging {
        jniLibs {
            // whisper.cpp finds its CPU backends by scanning the app's native
            // library folder, so the libraries must be extracted on install.
            useLegacyPackaging = true
            pickFirsts += "**/libc++_shared.so"
            pickFirsts += "**/libonnxruntime.so"
            // The .aar's C API library, unless the patched one is used in its place.
            if (speakersLibs == null) pickFirsts += "**/libsherpa-onnx-c-api.so" else excludes += "**/libsherpa-onnx-c-api.so"
        }
    }
    sourceSets["full"].assets.srcDir(bundledModelDir)
}

dependencies {
    implementation(project(":llama"))
    implementation(files(sherpaAar))
    implementation(files(whatsappAar).builtBy(buildWhatsApp))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Signing up in a shared sheet: the user's permission from their Google account (GoogleAccess).
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    // Sharing groups' invitations as a QR code: drawn (ZXing), and scanned by
    // Google Play services' own scanner, without the camera permission.
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // Android's org.json is stubbed out in unit tests
}
