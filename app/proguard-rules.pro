# Keep Room entities/DAOs metadata generated at build time.
-keepclassmembers class dev.nuvibe.player.data.local.** { *; }

# Media3 uses reflection for some session callbacks.
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# ONNX Runtime finds its Java classes from native code by name.
-keep class ai.onnxruntime.** { *; }
