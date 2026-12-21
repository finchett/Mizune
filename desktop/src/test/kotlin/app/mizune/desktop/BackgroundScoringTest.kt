package app.mizune.desktop

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Words counted before any card asks, and what removing the media folder leaves behind. */
class BackgroundScoringTest {
    private val node = "app/mizune-test-background-scoring"
    private val fixture = ServerFixture(node)
    private val app = fixture.app

    @After
    fun tidy() {
        app.close()
        fixture.close()
    }

    @Test
    fun theMediaFolderIsCountedWithoutACardOnScreen() = runBlocking {
        val video = File(fixture.root, "Paper Planes/Paper Planes - 01.mkv")
        File(video.parentFile, "Paper Planes - 01.ja.srt").writeText("1\n00:00:00,000 --> 00:00:01,000\n今日は勉強\n")
        val kept = File(fixture.dir, "cache/comprehension")
        assertTrue(kept.listFiles().isNullOrEmpty())
        app.backgroundScoring.run(0)
        assertEquals(1, kept.listFiles().orEmpty().size)
        assertFalse(app.backgroundScoring.busy)
    }

    @Test
    fun removingTheMediaFolderKeepsTheFilesAndTheProgress() {
        val video = File(fixture.root, "Paper Planes/Paper Planes - 01.mkv")
        // someone who had a folder before the welcome existed, so nothing says they've been through it
        val before = Settings(node)
        before.removeLibraryRoot()
        assertNull(before.libraryRoot)
        assertTrue(video.isFile)
        assertEquals(620.0, before.position(video.path), 0.0)
        val relaunched = Settings(node)
        assertNull(relaunched.libraryRoot)
        assertTrue(relaunched.onboarded)
    }
}
