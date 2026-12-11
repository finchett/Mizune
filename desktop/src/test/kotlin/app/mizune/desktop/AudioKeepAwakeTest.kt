package app.mizune.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioKeepAwakeTest {
    @Test
    fun silencePlaysWhileTheVideoDoesAndForAWhileAfter() = runBlocking {
        val paused = MutableStateFlow(true)
        var starts = 0
        var playing = false
        val job = Job(coroutineContext[Job])
        CoroutineScope(coroutineContext + job).run {
            keepAudioAwake(paused, linger = 200) {
                starts++
                playing = true
                try {
                    awaitCancellation()
                } finally {
                    playing = false
                }
            }
            delay(50)
            assertEquals("nothing before the video plays", false to 0, playing to starts)
            paused.value = false
            delay(50)
            assertEquals("plays with the video", true to 1, playing to starts)
            // a short pause, as between lines: it goes on, and isn't started again after
            paused.value = true
            delay(80)
            paused.value = false
            delay(50)
            assertEquals("goes on through a short pause", true to 1, playing to starts)
            // a long one: it stops
            paused.value = true
            delay(400)
            assertEquals("stops after a long pause", false to 1, playing to starts)
            paused.value = false
            delay(50)
            assertEquals("starts again with the video", true to 2, playing to starts)
        }
        job.cancel()
    }
}
