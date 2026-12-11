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
# Spec 008: streaming KeywordSpotter ("say nudge to finish"); JNI reads these fields by name.
# Spec 010: { *; } also keeps the KeywordSpotter(AssetManager, KeywordSpotterConfig) constructor and
# the native newFromAsset() used to load the bundled assets/kws model.
-keep class com.k2fsa.sherpa.onnx.KeywordSpotter { *; }
-keep class com.k2fsa.sherpa.onnx.KeywordSpotterConfig { *; }
-keep class com.k2fsa.sherpa.onnx.KeywordSpotterResult { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineStream { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineParaformerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineNeMoCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineToneCtcModelConfig { *; }
# Silero VAD: "finish when I stop talking" (silence auto-stop) and silence trimming before offline
# speech-to-text. The JNI reads every config field by name and builds SpeechSegment through its
# constructor, so R8 must keep these classes and members intact; without them the native loader
# aborts the whole process (NoSuchFieldError -> "JNI DETECTED ERROR") as soon as recording starts.
-keep class com.k2fsa.sherpa.onnx.Vad { *; }
-keep class com.k2fsa.sherpa.onnx.VadModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.SileroVadModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.TenVadModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.SpeechSegment { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Keep Apache Commons Compress quiet on optional Java modules
-dontwarn org.apache.commons.compress.**

# Keep OkHttp optional platform warnings quiet under R8 full mode
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
