package dev.tehcmanmax.saynudge.audio

import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Plays back recorded voice reminders directly inside reminder cards and Bin items.
 */
class AudioPlayerController {

    private val _playingReminderId = MutableStateFlow<Long?>(null)
    val playingReminderId: StateFlow<Long?> = _playingReminderId.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null

    fun togglePlayback(reminderId: Long, audioFilePath: String) {
        if (_playingReminderId.value == reminderId) {
            stop()
            return
        }

        stop()
        val file = File(audioFilePath)
        if (!file.exists() || file.length() <= 44L) return

        val player = MediaPlayer()
        try {
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener {
                stop()
            }
            player.setOnErrorListener { _, _, _ ->
                stop()
                true
            }
            player.prepare()
            player.start()
            mediaPlayer = player
            _playingReminderId.value = reminderId
        } catch (_: Exception) {
            runCatching { player.release() }
            _playingReminderId.value = null
        }
    }

    fun stop() {
        mediaPlayer?.let { player ->
            runCatching {
                if (player.isPlaying) player.stop()
            }
            runCatching { player.release() }
        }
        mediaPlayer = null
        _playingReminderId.value = null
    }
}
