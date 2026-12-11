# Star OS release rules (R8). Every rule says why it is needed.

# Web pages call these by name (window.StarBridge.focus/blur). Only methods marked
# @JavascriptInterface are reachable from a page; keep exactly those, nothing else of the class.
-keepattributes JavascriptInterface
-keepclassmembers class com.staros.vr.web.WebTab$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}

# SteamVR bridge (native/alvr): Rust exports Java_com_staros_vr_stream_AlvrNative_*, found by name.
-keep class com.staros.vr.stream.AlvrNative { native <methods>; }
# ALVR calls requestPermissions on its context; ours does nothing (no microphone prompt).
-keep class com.staros.vr.stream.AlvrContext { public void requestPermissions(java.lang.String[], int); }

# Hand tracking (MediaPipe, Apache-2.0) ships no rules: its C++ calls back into its Java classes by
# name (graph, packets, callbacks, exceptions), so its classes keep their names and members.
-keep class com.google.mediapipe.** { *; }
-keep interface com.google.mediapipe.** { *; }
# Its settings are protobuf-lite messages, read by field name through reflection.
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
# MediaPipe logs through Flogger, which finds its backend by class name.
-keep class com.google.common.flogger.backend.system.** { *; }
-keep class com.google.common.flogger.backend.** { *; }

# Compile-time-only annotations referenced by Guava, Flogger and protobuf (not in the app at run time).
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn afu.org.checkerframework.**
# AutoValue annotations MediaPipe was compiled with (source-only, never loaded).
-dontwarn com.google.auto.value.**
# MediaPipe's on-device LLM image embedder: its runtime is excluded on purpose (see build.gradle.kts)
# and Star OS never creates an image embedder.
-dontwarn com.google.ai.edge.litertlm.**
# Graph profiling and graph templates: not shipped in the AAR, and the hand tracker uses neither.
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
