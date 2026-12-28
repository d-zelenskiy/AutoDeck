# sherpa-onnx JNI: native code resolves Kotlin/Java classes by name, so keep everything.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Piper model archive extraction (org.tukaani.xz is pulled in by commons-compress).
-dontwarn org.apache.commons.compress.**
-keep class org.apache.commons.compress.** { *; }
-keep class org.tukaani.xz.** { *; }
