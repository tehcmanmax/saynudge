package dev.tehcmanmax.saynudge.ai

import android.content.res.AssetManager

/** [KeywordModelAssets] backed by the APK's [AssetManager] (the same source sherpa-onnx loads). */
class AndroidKeywordModelAssets(private val assetManager: AssetManager) : KeywordModelAssets {

    override fun sizeOf(path: String): Long? = try {
        // `.onnx` assets are stored uncompressed (noCompress), so openFd gives the exact length;
        // fall back to the stream for compressed assets (available() is the asset's full length).
        runCatching { assetManager.openFd(path).use { it.length } }.getOrNull()
            ?.takeIf { it >= 0L }
            ?: assetManager.open(path).use { it.available().toLong() }
    } catch (_: Throwable) { // never crash the recording path on an asset read (spec 010 REQ-08)
        null
    }

    override fun readText(path: String): String? = try {
        assetManager.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: Throwable) { // never crash the recording path on an asset read (spec 010 REQ-08)
        null
    }
}
