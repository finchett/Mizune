package app.mizune.desktop

import app.mizune.subs.ImageSubtitles
import app.mizune.subs.MatroskaSubtitleExtractor
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * Decoded VobSub and DVB lines read with the bundled English model. Skips itself where there's no
 * libtesseract. `vobsub-dvb.mkv` is core's `ffmpeg-vobsub-dvb.mkv` (see its DiscPicturesTest).
 */
class DiscPicturesOcrTest {
    @Test
    fun readsAVobSubAndADvbLine() {
        assumeTrue("no libtesseract here", runCatching { TesseractLib.INSTANCE }.isSuccess)
        val dir = Files.createTempDirectory("mizune-disc").toFile()
        try {
            val video = File(dir, "video.mkv")
            javaClass.getResourceAsStream("/vobsub-dvb.mkv")!!.use { video.writeBytes(it.readBytes()) }
            val tracks = RandomAccessFile(video, "r").use { MatroskaSubtitleExtractor(it.channel).extractAll().second }
            val data = TesseractRecognizer.dataDir(File(dir, "ocr"), listOf("eng"))
            TesseractRecognizer(data, "eng").use { recognizer ->
                for (track in tracks) {
                    val text = ImageSubtitles.clean(recognizer.read(track.image(1)!!), japanese = false)
                    assertEquals("Today we study outside", text)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
