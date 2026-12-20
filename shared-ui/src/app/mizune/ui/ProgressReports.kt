package app.mizune.ui

import app.mizune.servers.ServerStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Tells a media server that playback started, then where it is: every so often, and when [now] asks. */
class ProgressReports(private val stream: ServerStream) {
    private val due = Channel<Unit>(Channel.CONFLATED)

    /** Asked for after a seek or a pause. */
    fun now() {
        due.trySend(Unit)
    }

    /** Reports for as long as [scope] lasts; the player's state is read through the functions. */
    fun start(scope: CoroutineScope, position: () -> Double, duration: () -> Double, paused: () -> Boolean) {
        stream.started()
        scope.launch {
            for (ignored in due) {
                // the seek or pause that asked for it takes a moment to show
                delay(SETTLE_MS)
                if (duration() > 0) stream.progress(position(), paused())
                delay(GAP_MS)
            }
        }
        scope.launch {
            while (true) {
                delay(EVERY_MS)
                if (!paused()) now()
            }
        }
    }

    private companion object {
        const val EVERY_MS = 10_000L
        const val SETTLE_MS = 300L
        /** At least this long between two reports, however often the user seeks. */
        const val GAP_MS = 1_000L
    }
}
