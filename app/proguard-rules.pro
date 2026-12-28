# Library consumer rules protect their own JNI and reflection entry points.
# Preserve generic information used by QuickJS typed bindings and Kotlin reflection.
-keepattributes Signature,InnerClasses,EnclosingMethod

# ONNX Runtime's JNI looks up tensor metadata, exceptions and constructors by
# their Java names. Its Android AAR does not supply consumer keep rules.
-keep class ai.onnxruntime.** { *; }

# Tencent TBS / Offline WebX5Core reflection & JNI entry points
-keep class com.tencent.smtt.** { *; }
-keep class com.tencent.tbs.** { *; }
-dontwarn com.tencent.smtt.**
-dontwarn com.tencent.tbs.**

# MobileSDUTLite (Lysoft) Gson models & X5 JSBridge
-keep class cn.bg7qvu.sdutplus.lysoft.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
