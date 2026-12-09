package dev.tehcmanmax.saynudge.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Readiness of the "nudge" keyword model that ships inside the APK (spec 010, REQ-04/REQ-08).
 *
 * The model is bundled, so it is ready from the first launch: [ready] starts `true` and only turns
 * `false` if a check finds the bundled assets unreadable. Only successful checks are remembered;
 * a failed check is repeated on the next recording, so a failure disables detection for that
 * recording only and never crashes the app.
 */
class BundledNudgeKeywordModel(private val assets: KeywordModelAssets) {

    private val _ready = MutableStateFlow(true)

    /** Drives the Capture hint ("Say “nudge” or tap × to finish") together with the toggle. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    @Volatile
    private var verified = false

    @Volatile
    var lastStatus: BundledKeywordModelStatus? = null
        private set

    /** Cheap once the bundled files have been verified; re-checks after a failure. */
    fun isAvailable(): Boolean = verified || verify()

    /**
     * Full pre-flight check (file sizes, keyword tokens, keyword line). Always re-reads the assets;
     * run on a background thread right before every native load.
     */
    fun verify(): Boolean {
        val status = NudgeKeywordModel.checkBundledModel(assets)
        val ok = status == BundledKeywordModelStatus.READY
        lastStatus = status
        verified = ok
        _ready.value = ok
        return ok
    }
}
