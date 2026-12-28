package app.mizune.desktop

import app.mizune.desktop.mpv.MpvLib
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Cuts a clip and a frame with the real libmpv, which needs its libopus and libaom encoders. From the
 * minute-long test episode, or a real video in MIZUNE_TEST_VIDEO. Skips itself where there's no libmpv,
 * unless MIZUNE_TEST_MPV is set (CI, for the bundled one).
 */
class VideoClipsTest {
    private val dir = Files.createTempDirectory("card-media").toFile()
    private val realVideo = System.getenv("MIZUNE_TEST_VIDEO")?.let(::File)?.takeIf { it.isFile }
    private val video = realVideo ?: File(dir, "episode.mkv").also { file ->
        javaClass.getResourceAsStream("/episode.mkv")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
    }
    /** Past a real video's opening; the test episode is only a minute long. */
    private val from = if (realVideo != null) 60.0 else 20.0

    @Before fun libmpvLoads() {
        val loaded = runCatching { MpvLib.INSTANCE }
        if (System.getenv("MIZUNE_TEST_MPV") == null) assumeTrue("no libmpv here", loaded.isSuccess)
        loaded.getOrThrow()
    }

    @After fun deleteFiles() {
        dir.deleteRecursively()
    }

    @Test fun audioClipIsOpus() {
        val out = File(dir, "clip.ogg")
        assertTrue(VideoClips.audioClip(video.path, from, from + 2.5, null, out))
        // an Ogg page starts every Ogg file; the Opus header follows in the first page
        val head = out.readBytes().take(64).toByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(head, head.startsWith("OggS") && "OpusHead" in head)
        assertTrue("${out.length()} bytes", out.length() in 2_000..40_000)
    }

    @Test fun screenshotIsSmallAvif() {
        val out = File(dir, "frame.avif")
        assertTrue(VideoClips.screenshot(video.path, from + 1, 360, out))
        val head = out.readBytes().take(32).toByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(head, "ftypavif" in head)
        assertTrue("${out.length()} bytes", out.length() in 1_000..60_000)
    }

    @Test fun animationIsAnimatedAvif() {
        val out = File(dir, "line.avif")
        assertTrue(VideoClips.animation(video.path, from, from + 2, 360, out))
        // "avis" is the brand of an AVIF image sequence, which plays; "avif" alone is a still
        val head = out.readBytes().take(32).toByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(head, "ftypavis" in head)
        assertTrue("${out.length()} bytes", out.length() in 2_000..200_000)
    }
}
