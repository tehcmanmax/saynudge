# Keep Kotlinx Serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.tehcmanmax.saynudge.**$$serializer { *; }
-keepclassmembers class dev.tehcmanmax.saynudge.** {
    *** Companion;
}
-keepclasseswithmembers class dev.tehcmanmax.saynudge.** {
    kotlinx.serialization.KSerializer serializer(...);
}
