# Keep UniFFI-generated JNI entry points and records.
-keep class com.bdhackers.aputui.engine.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
