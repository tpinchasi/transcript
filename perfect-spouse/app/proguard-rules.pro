# R8 for release builds (Google Play counts obfuscation: under 25% hurts the
# app's visibility). What it mustn't rename or remove is what native code
# finds by name.

# The engine's JNI functions are named after their classes and methods
# (Java_io_github_tpinchasi_calltranscripts_…): kept by the default rules,
# which keep classes with native methods. The progress callbacks aren't
# called from Kotlin at all, only looked up by name from C++ (onProgress), so
# R8 would remove or rename them.
# Thrown by name from the JNI bridges (llama_jni.cpp, whisper_jni.cpp).
-keep class io.github.tpinchasi.calltranscripts.llama.EngineFailure { <init>(java.lang.String); }
-keep interface io.github.tpinchasi.calltranscripts.WhisperLib$ProgressListener { *; }
-keep interface io.github.tpinchasi.calltranscripts.llama.LlamaLib$ProgressListener { *; }
-keepclassmembers class * implements io.github.tpinchasi.calltranscripts.WhisperLib$ProgressListener { void onProgress(int); }
-keepclassmembers class * implements io.github.tpinchasi.calltranscripts.llama.LlamaLib$ProgressListener { void onProgress(int, int, int); }

# The WhatsApp link (gomobile) keeps its own classes: whatsapp/build.sh.

# Stack traces in Play's crash reports: deobfuscated with the mapping file
# that goes into the bundle; line numbers kept for them.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# sherpa-onnx's Kotlin API (Listen: its keyword spotter and streaming
# recognizer): its native code makes the result objects and reads the config
# objects' fields by name (KeywordSpotterResult's constructor, 30.10.2026:
# NoSuchMethodError once shrunk), so none of it is renamed or stripped.
-keep class com.k2fsa.sherpa.onnx.** { *; }
