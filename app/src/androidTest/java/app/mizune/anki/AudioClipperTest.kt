package app.mizune.anki

import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class AudioClipperTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cache = File(context.cacheDir, "anki").apply { mkdirs() }
    private val dir = Files.createTempDirectory(cache.toPath(), "clip").toFile()

    // A test pattern with a tone in AC-3 and silence in AAC. Android 11's Matroska
    // reader lists only the AAC track, so taking its first track gives the wrong sound.
    private val video = File(dir, "card-audio.mkv").also { file ->
        instrumentation.context.assets.open(file.name).use { input -> file.outputStream().use { input.copyTo(it) } }
    }
    private val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", video)

    @After fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test fun clipsTheSelectedTrackEvenWhenAndroidOmitsTheFirst() {
        for (aid in 1..2) {
            val out = File(dir, "track-$aid.ogg")
            assertTrue(AudioClipper.clip(context, uri, 0.2, 1.0, aid, out, trackCount = 2))
            val header = out.readBytes().take(64).toByteArray().toString(Charsets.ISO_8859_1)
            assertTrue(header.startsWith("OggS") && "OpusHead" in header)
            val pcm = checkNotNull(AudioClipper.decodeWithMpv(context, Uri.fromFile(out), 0.0, 2.0, 1))
            assertTrue("track $aid has ${pcm.size} samples", pcm.size in 36_000..41_000)
            val tone = pcm.any { abs(it) > 0.03f }
            if (aid == 1) assertTrue(tone) else assertFalse(tone)
        }
    }

    @Test fun anEmptyIntervalHasNoAudio() {
        val out = File(dir, "empty.ogg")
        assertFalse(AudioClipper.clip(context, uri, -1.0, 0.0, 1, out))
        assertFalse(out.exists())
    }
}
