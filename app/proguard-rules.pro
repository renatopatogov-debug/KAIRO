# Keep Kotlinx Serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.kairo.app.**$$serializer { *; }
-keepclassmembers class com.kairo.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.kairo.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
