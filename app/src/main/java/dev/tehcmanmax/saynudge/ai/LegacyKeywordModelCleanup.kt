package dev.tehcmanmax.saynudge.ai

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Spec 010, REQ-06: Saynudge v0.3.0 downloaded the "nudge" keyword model to
 * `filesDir/sherpa_models/kws-gigaspeech-3.3m` (archive staged as
 * `cacheDir/kws-gigaspeech-3.3m.tar.bz2.part`). The model now ships in the APK, so those leftovers
 * are deleted to free ~5 MB.
 *
 * Runs on every app start off the main thread. Once the leftovers are gone it is a no-op (two
 * directory listings); if a deletion fails it is simply retried on the next start. Only entries
 * named exactly [LEGACY_MODEL_ID] or `[LEGACY_MODEL_ID].<suffix>` (temp/partial variants) are
 * touched, so the offline speech-to-text model directories next to them are never affected.
 * Symbolic links are deleted as links and never followed.
 */
object LegacyKeywordModelCleanup {
    const val LEGACY_MODEL_ID = "kws-gigaspeech-3.3m"

    data class Outcome(
        val deleted: List<File>,
        val failures: List<Pair<File, Exception>>
    )

    fun isLegacyEntryName(name: String): Boolean =
        name == LEGACY_MODEL_ID || name.startsWith("$LEGACY_MODEL_ID.")

    /** Leftovers of the v0.3.0 download inside [sherpaRoot] and [cacheDir]. Missing dirs → none. */
    fun legacyEntries(sherpaRoot: File, cacheDir: File): List<File> =
        listOf(sherpaRoot, cacheDir).flatMap { dir ->
            dir.listFiles().orEmpty().filter { isLegacyEntryName(it.name) }.sortedBy { it.name }
        }

    /** Deletes every legacy entry; never throws, reports what failed for local logging. */
    fun run(sherpaRoot: File, cacheDir: File): Outcome {
        val deleted = mutableListOf<File>()
        val failures = mutableListOf<Pair<File, Exception>>()
        val entries = try {
            legacyEntries(sherpaRoot, cacheDir)
        } catch (error: SecurityException) {
            return Outcome(emptyList(), listOf(sherpaRoot to error))
        }
        for (entry in entries) {
            try {
                deleteTree(entry.toPath())
                deleted += entry
            } catch (error: IOException) {
                failures += entry to error
            } catch (error: SecurityException) {
                failures += entry to error
            }
        }
        return Outcome(deleted, failures)
    }

    /** Recursive delete that does not follow symbolic links (a link is removed, not its target). */
    private fun deleteTree(root: Path) {
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }
}
