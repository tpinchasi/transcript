pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "PerfectSpouse"
include(":app", ":llama")
// The same on-device engine as the Call Transcripts app (../android): its
// llama.cpp module is used as is, so both apps summarize the same way.
project(":llama").projectDir = file("../android/llama")
// Per Snapdragon chip, the speakers' voiceprints on its NPU: Qualcomm's QNN
// runtime and the model prepared for it (speakers/module.gradle.kts).
for (chip in listOf("sm8650", "sm8750", "sm8850")) {
    include(":speakers_$chip")
    project(":speakers_$chip").projectDir = file("speakers/$chip")
}
