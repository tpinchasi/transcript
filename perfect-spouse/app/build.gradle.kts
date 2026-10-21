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

// The Hebrew whisper model is built into the APK (~810MB), as in Call
// Transcripts: it's made on the Mac (deploy.sh), not downloadable as is.
// The summary and pictures models are downloaded by the app on first start.
// In the Google Play version it's in an install-time asset pack instead
// (../whispermodel; a bundle's base is capped at 200MB): Play installs it
// with the app, and it's read from the assets just the same.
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

val preparePackedModel by tasks.registering(Sync::class) {
    from(prepareBundledModel)
    // Where Models looks for it: assets/models/, as when it's built in.
    into(rootProject.projectDir.resolve("whispermodel/src/main/assets/models"))
}

tasks.named("preBuild") { dependsOn(fetchNativeDeps, prepareBundledModel, buildWhatsApp) }
tasks.matching { it.name.startsWith("assetPack") || it.name.contains("AssetPack") || it.name == "bundlePlayRelease" }
    .configureEach { dependsOn(preparePackedModel) }

android {
    namespace = "io.github.tpinchasi.perfectspouse"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "io.github.tpinchasi.perfectspouse"
        minSdk = 29
        targetSdk = 36
        versionCode = 22
        versionName = "0.9.13"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            // 16 KB pages (Android 15+ devices may use them; Google Play asks for it).
            cmake { arguments += listOf("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON") }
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
    assetPacks += ":whispermodel"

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
            pickFirsts += listOf("**/libsherpa-onnx-c-api.so", "**/libonnxruntime.so")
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
