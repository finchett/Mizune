package app.mizune.subs

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class EmbeddedSubtitleCacheTest {
    @Test
    fun keepsWhichLinesAreSigns() {
        val dir = Files.createTempDirectory("mizune-subs").toFile()
        try {
            val tracks = listOf(SubtitleTrack("English", "en", listOf(Cue(1.0, 3.0, "Is anyone here?"), Cue(1.0, 3.0, "Notice", sign = true))))
            EmbeddedSubtitleCache(dir).load("made-up video|1|2") { tracks }
            val again = EmbeddedSubtitleCache(dir).load("made-up video|1|2") { error("read from the cache") }
            assertEquals(tracks, again)
        } finally {
            dir.deleteRecursively()
        }
    }
}
