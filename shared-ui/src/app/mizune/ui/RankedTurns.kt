package app.mizune.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Lets [permits] callers work at once. A free place goes to the waiter with the lowest rank, asked
 * at that moment, so that a video scrolled into view moves ahead of those already waiting.
 */
class RankedTurns(permits: Int) {
    private class Waiter(val rank: () -> Long, val go: CompletableDeferred<Unit> = CompletableDeferred())

    private var free = permits
    private val waiting = mutableListOf<Waiter>()

    suspend fun <T> take(rank: () -> Long, block: suspend () -> T): T {
        acquire(rank)
        try {
            return block()
        } finally {
            release()
        }
    }

    private suspend fun acquire(rank: () -> Long) {
        val waiter = synchronized(this) {
            if (free > 0) {
                free--
                return
            }
            Waiter(rank).also(waiting::add)
        }
        try {
            waiter.go.await()
        } catch (e: CancellationException) {
            // given a place just as it was cancelled: pass the place on
            if (!synchronized(this) { waiting.remove(waiter) }) release()
            throw e
        }
    }

    private fun release() {
        synchronized(this) {
            val next = waiting.minByOrNull { it.rank() }
            if (next == null) free++ else {
                waiting.remove(next)
                next.go.complete(Unit)
            }
        }
    }
}

/** Videos on screen go first; among those, a first figure goes before the rest of a track. */
fun scoringRank(visible: Boolean, sample: Boolean, order: Int): Long =
    ((if (visible) 0L else 2L) + (if (sample) 0L else 1L)) * Int.MAX_VALUE + order
