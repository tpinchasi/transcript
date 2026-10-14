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
include(":app", ":llama", ":whispermodel")
// The same on-device engine as the Call Transcripts app (../android): its
// llama.cpp module is used as is, so both apps summarize the same way.
project(":llama").projectDir = file("../android/llama")
