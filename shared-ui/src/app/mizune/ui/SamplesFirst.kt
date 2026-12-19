package app.mizune.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Takes turns at the dictionary while videos are scored. A video waiting for its first figure goes
 * ahead of the rest of other videos' tracks, including batches that were already queued.
 */
class SamplesFirst {
    private val turn = Mutex()
    private val waiting = MutableStateFlow(0)

    suspend fun <T> sample(block: () -> T): T {
        waiting.update { it + 1 }
        try {
            return turn.withLock { block() }
        } finally {
            waiting.update { it - 1 }
        }
    }

    suspend fun <T : Any> rest(block: () -> T): T {
        while (true) {
            waiting.first { it == 0 }
            // a sample may have arrived while this batch was queued
            turn.withLock { if (waiting.value == 0) block() else null }?.let { return it }
        }
    }
}
