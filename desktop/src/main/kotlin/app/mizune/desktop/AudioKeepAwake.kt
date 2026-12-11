package app.mizune.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem

/**
 * Keeps Bluetooth headphones on a Mac listening between lines. mpv stops its audio while paused;
 * the headphones let the sound go a moment later and take a moment to bring it back, so the start
 * of a line played after a pause or a jump went unheard (Anki, on mpv too, does the same). Silence
 * played from when the video plays until [linger] after it pauses keeps them listening. After that
 * it stops: macOS counts any sound, silent or not, as a reason not to sleep.
 *
 * mpv's own audio-stream-silence does this too, but breaks seeking with its avfoundation output,
 * which it falls back to whenever coreaudio refuses a file (a mono one, say).
 */
internal fun CoroutineScope.keepAudioAwake(
    paused: StateFlow<Boolean>,
    linger: Long = KEEP_AWAKE_LINGER_MS,
    silence: suspend () -> Unit = ::playSilence,
) {
    launch {
        var playing: Job? = null
        paused.collectLatest { isPaused ->
            if (isPaused) {
                delay(linger)
                playing?.cancel()
                playing = null
            } else if (playing?.isActive != true) {
                playing = launch { silence() }
            }
        }
    }
}

/** On a Mac: other systems' Bluetooth doesn't have the trouble. */
internal val keepsAudioAwake = "mac" in System.getProperty("os.name").orEmpty().lowercase()

/** How long after a pause the silence goes on: long enough to read a line and play the next. */
internal const val KEEP_AWAKE_LINGER_MS = 120_000L

/** Plays silence until cancelled; with no sound output to play it on, does nothing. */
private suspend fun playSilence() = runInterruptible(Dispatchers.IO) {
    val format = AudioFormat(44_100f, 16, 2, true, false)
    // a tenth of a second at a time
    val zeros = ByteArray(format.frameSize * 4_410)
    val line = runCatching { AudioSystem.getSourceDataLine(format).apply { open(format, zeros.size * 2); start() } }
        .getOrNull() ?: return@runInterruptible
    try {
        while (!Thread.currentThread().isInterrupted) line.write(zeros, 0, zeros.size)
    } finally {
        line.stop()
        line.close()
    }
}
