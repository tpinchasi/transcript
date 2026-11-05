plugins {
    // 8.10: Android 16 (API 36), which Google Play asks of new apps.
    id("com.android.application") version "8.10.1" apply false
    id("com.android.library") version "8.10.1" apply false
    id("com.android.dynamic-feature") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}

// The llama module is Call Transcripts' (../android/llama, see
// settings.gradle.kts): build it into this project's build folder, so the
// two apps' builds don't share outputs.
project(":llama") {
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("llama"))
}

// A Snapdragon chip's speakers' module (settings.gradle.kts; its manifest in
// speakers/<chip>): Qualcomm's QNN runtime for the chip's NPU and the
// speakers' voiceprint model prepared for it, from the NPU kit
// (../android/npu/build-speakers.sh); no code. Google Play installs it with
// the app on phones with that chip only (the manifest's device group,
// app/device_targeting_config.xml): ~18MB more for them, nothing for
// others. The app looks for the model in its assets (Diarization.kt); the
// libraries go where its own are.
subprojects {
    if (!name.startsWith("speakers_")) return@subprojects
    val chip = name.substringAfter('_').uppercase()
    val npuKit = (findProperty("npuKit") as String?)?.let(::File) ?: File(System.getProperty("user.home"), ".cache/npu-kit")
    val kit = npuKit.resolve("speakers/$chip")
    apply(plugin = "com.android.dynamic-feature")
    extensions.configure<com.android.build.api.dsl.DynamicFeatureExtension> {
        namespace = "io.github.tpinchasi.perfectspouse.speakers.${chip.lowercase()}"
        compileSdk = 36
        defaultConfig { minSdk = 29 }
        // As the app's.
        flavorDimensions += "store"
        productFlavors {
            create("full")
            create("play")
        }
        sourceSets["main"].jniLibs.srcDir(kit.resolve("jniLibs"))
        sourceSets["main"].assets.srcDir(kit.resolve("assets"))
        androidResources { noCompress += "bin" }
        // Extracted on install, as the app's own: the NPU loads its side by path.
        packaging { jniLibs { useLegacyPackaging = true } }
    }
    dependencies { "implementation"(project(":app")) }
}
