package app.mizune.desktop

import app.mizune.ui.SamplesFirst
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.joinAll
import org.junit.Assert.assertEquals
import org.junit.Test

class SamplesFirstTest {
    @Test fun aSampleGoesAheadOfBatchesAlreadyQueued() = runBlocking {
        val turns = SamplesFirst()
        val order = mutableListOf<String>()
        lateinit var queued: List<Job>
        turns.rest {
            // both queue while this batch holds the turn, the sample last
            queued = listOf(
                launch(start = CoroutineStart.UNDISPATCHED) { turns.rest { order += "rest" } },
                launch(start = CoroutineStart.UNDISPATCHED) { turns.sample { order += "sample" } },
            )
            order += "running"
        }
        queued.joinAll()
        assertEquals(listOf("running", "sample", "rest"), order)
    }
}
