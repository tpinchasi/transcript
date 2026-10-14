plugins {
    // 8.10: Android 16 (API 36), which Google Play asks of new apps.
    id("com.android.application") version "8.10.1" apply false
    id("com.android.library") version "8.10.1" apply false
    id("com.android.asset-pack") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}

// The llama module is Call Transcripts' (../android/llama, see
// settings.gradle.kts): build it into this project's build folder, so the
// two apps' builds don't share outputs.
project(":llama") {
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("llama"))
}
