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

# Keep Vosk & JNA native bindings for 100% offline speech recognition
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-dontwarn com.sun.jna.**

# Keep WorkManager worker constructor referenced by reflection
-keep class dev.tehcmanmax.saynudge.reminders.DailyLifecycleWorker { *; }

# Keep OkHttp optional platform warnings quiet under R8 full mode
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
