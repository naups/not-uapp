## Native JNI bridge
-keep class com.notuapp.audio.NativeUsbEngine { *; }

## Rules for NewPipeExtractor / Mozilla Rhino
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

## Strip verbose/debug Logcat calls in release builds (preserve info/warn/error)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
