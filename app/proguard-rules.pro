# Keep Kotlinx Serialization generated serializers and metadata for R8 full mode
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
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
-keepclassmembers enum com.kairo.app.** { *; }

# Keep @Serializable model classes and fields in KairoModels
-if @kotlinx.serialization.Serializable class com.kairo.app.model.**
-keepclassmembers class <1> {
    <fields>;
}

# OkHttp / Okio optional JVM/platform classes not present on Android
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
