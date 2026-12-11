package dev.tehcmanmax.saynudge.ai

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * sherpa-onnx's JNI looks up its Kotlin classes, fields and constructors by name. If R8 strips or
 * renames one, the release build aborts the whole process (not a catchable exception) the first
 * time that native object is created — e.g. Silero VAD at the start of every recording. Debug
 * builds are not minified, so only these rules protect the shipped APK.
 */
class SherpaKeepRulesTest {

    private val appDir: File =
        listOf(File("."), File("app")).first { File(it, "proguard-rules.pro").isFile }

    private val keptClasses: Set<String> by lazy {
        val rule = Regex("""^-keep class com\.k2fsa\.sherpa\.onnx\.(\w+) \{ \*; }""")
        File(appDir, "proguard-rules.pro").readLines()
            .mapNotNull { rule.find(it.trim())?.groupValues?.get(1) }
            .toSet()
    }

    @Test
    fun everySherpaClassTheAppImportsIsKeptWholeForJni() {
        val importRule = Regex("""^import com\.k2fsa\.sherpa\.onnx\.(\w+)""")
        val imported = File(appDir, "src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file -> file.readLines().mapNotNull { importRule.find(it.trim())?.groupValues?.get(1) } }
            .toSet()
        assertTrue("No sherpa-onnx imports found; is the source path right?", imported.isNotEmpty())
        val missing = imported - keptClasses
        assertTrue("proguard-rules.pro must -keep { *; } these sherpa-onnx classes: $missing", missing.isEmpty())
    }

    @Test
    fun vadClassesReachedOnlyThroughJniAreKept() {
        // Not imported by app code, but read (TenVadModelConfig field) or constructed
        // (SpeechSegment) by the native VAD.
        val needed = setOf("Vad", "VadModelConfig", "SileroVadModelConfig", "TenVadModelConfig", "SpeechSegment")
        val missing = needed - keptClasses
        assertTrue("proguard-rules.pro is missing VAD keep rules: $missing", missing.isEmpty())
    }
}
