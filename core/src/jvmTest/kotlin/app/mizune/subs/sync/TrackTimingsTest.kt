package app.mizune.subs.sync

import app.mizune.subs.Cue
import app.mizune.subs.SubtitleTrack
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class TrackTimingsTest {
    private val timings = TrackTimings(Files.createTempDirectory("timings").toFile().apply { deleteOnExit() })
    private val track = SubtitleTrack("Dialogue (ja)", "ja", listOf(Cue(1.0, 2.0, "a"), Cue(3.0, 4.0, "b")))

    @Test
    fun aTrackIsShownAsItWasLinedUpUntilThatsUndone() {
        assertSame(track, timings.timed("video", track))
        timings.set("video", track.name, SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 1.5))))
        assertEquals(listOf(2.5, 4.5), timings.timed("video", track).cues.map { it.start })
        // another video's track of the same name isn't
        assertSame(track, timings.timed("other", track))
        timings.clear("video", track.name)
        assertSame(track, timings.timed("video", track))
    }

    @Test
    fun aTrackNothingFitIsLeftAsItCame() {
        timings.set("video", track.name, null)
        assertEquals(TrackTimings.Timing.Unsure, timings.get("video", track.name))
        assertSame(track, timings.timed("video", track))
    }

    @Test
    fun theTimingsSayWhenTheyChange() {
        val before = timings.identities("video")
        timings.set("video", track.name, SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 1.5))))
        assertEquals(before.size + 1, timings.identities("video").size)
    }
}
