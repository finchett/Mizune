package app.mizune.desktop

import app.mizune.desktop.mpv.MpvLib
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files

/**
 * Listens to the minute-long test episode with the real libmpv. Skips itself where there's no libmpv,
 * unless MIZUNE_TEST_MPV is set (CI, for the bundled one).
 */
class VideoSpeechTest {
    @Test fun hearsTheWholeVideo() {
        val loaded = runCatching { MpvLib.INSTANCE }
        if (System.getenv("MIZUNE_TEST_MPV") == null) assumeTrue("no libmpv here", loaded.isSuccess)
        loaded.getOrThrow()
        val dir = Files.createTempDirectory("speech").toFile()
        try {
            val video = dir.resolve("episode.mkv")
            javaClass.getResourceAsStream("/episode.mkv")!!.use { input -> video.outputStream().use { input.copyTo(it) } }
            val speech = VideoSpeech.listen(video.path, "ja", dir.resolve("scratch"))
            // 100 a second
            assertTrue("${speech?.size} frames", speech != null && speech.size in 5_900..6_100)
        } finally {
            dir.deleteRecursively()
        }
    }
}
