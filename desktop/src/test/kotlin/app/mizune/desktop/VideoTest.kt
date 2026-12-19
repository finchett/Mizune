package app.mizune.desktop

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTest {
    /** Progress, watched marks, the recent list and track choices are stored under this. */
    @Test
    fun aLocalVideoIsKeptUnderItsAbsolutePath() {
        val name = "[Group] Show Name - 01 (1080p) [ABCD1234].mkv"
        for (file in listOf(File(name), File("Show Name", name), File(name).absoluteFile)) {
            assertEquals(file.absolutePath, LocalVideo(file).key)
            assertEquals(LocalVideo(file), LocalVideo(File(file.path)))
        }
    }
}
