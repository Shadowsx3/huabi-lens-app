# JNI entry points are resolved by name from native code — keep them.
-keepclasseswithmembernames,includedescriptorclasses class com.huabi.lens.bergamot.** {
    native <methods>;
}
-keep class com.huabi.lens.bergamot.BergamotNative { *; }
