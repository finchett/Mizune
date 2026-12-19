package app.mizune.desktop

import app.mizune.ui.RankedTurns
import app.mizune.ui.scoringRank
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RankedTurnsTest {
    @Test fun videosOnScreenGoFirstEvenWhenScrolledToAfterQueueing() = runBlocking {
        val turns = RankedTurns(1)
        val order = mutableListOf<String>()
        var onScreen = "b"
        fun queue(name: String, index: Int, sample: Boolean = true) = launch(start = CoroutineStart.UNDISPATCHED) {
            turns.take({ scoringRank(name == onScreen, sample, index) }) { order += name }
        }
        lateinit var queued: List<Job>
        turns.take({ 0 }) {
            queued = listOf(queue("a", 0), queue("b", 1), queue("c", 2), queue("d", 3, sample = false))
            queue("cancelled", 0).cancelAndJoin()
            onScreen = "c"
        }
        queued.joinAll()
        assertEquals(listOf("c", "a", "b", "d"), order)
        // every place was handed back
        turns.take({ 0 }) { order += "e" }
        assertEquals("e", order.last())
    }
}
