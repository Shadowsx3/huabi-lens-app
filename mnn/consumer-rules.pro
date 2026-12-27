-keep class com.huabi.lens.mnn.* { *; }
-keep class com.huabi.lens.mnn.internal.* { *; }

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class kotlin.Metadata { *; }
