# Preserve JNI entrypoint class and native method signatures from R8 shrinking/obfuscation.
-keep class com.example.nativecore.WjustNativeBridge {
    native <methods>;
    public static <methods>;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
