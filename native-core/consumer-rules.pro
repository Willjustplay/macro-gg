# Preserve JNI entrypoint class and exact native method signatures/descriptors from R8 shrinking/obfuscation.
-keep,includedescriptorclasses class com.example.nativecore.WjustNativeBridge {
    native <methods>;
    public static <methods>;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
