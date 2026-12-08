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

# Keep only the Sherpa-ONNX Offline ASR JNI classes & configs we actually use so R8 strips unused TTS/VAD/Online/QNN code
-keep class com.k2fsa.sherpa.onnx.OfflineRecognizer { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineRecognizerConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineRecognizerResult { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineStream { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineFireRedAsrModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineFireRedAsrCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineDolphinModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineZipformerCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineWenetCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineMedAsrCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineCohereTranscribeModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineCtcFstDecoderConfig { *; }
-keep class com.k2fsa.sherpa.onnx.FeatureConfig { *; }
-keep class com.k2fsa.sherpa.onnx.HomophoneReplacerConfig { *; }
-keep class com.k2fsa.sherpa.onnx.QnnConfig { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Keep Apache Commons Compress quiet on optional Java modules
-dontwarn org.apache.commons.compress.**

# Keep OkHttp optional platform warnings quiet under R8 full mode
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
