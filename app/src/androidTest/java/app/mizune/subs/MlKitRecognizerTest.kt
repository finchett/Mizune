package app.mizune.subs

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ML Kit reads subtitle lines drawn here as PGS pictures come out of the decoder: grey, dark text
 * on white, at a Blu-ray subtitle's size. Run on the phone; the test APK must be signed like the
 * installed app, so build both as release:
 *
 *     ./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest -PtestBuildType=release -PmizuneKeystore=...
 *     adb install -r app/build/outputs/apk/release/app-release.apk
 *     adb install -r app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
 *     adb shell am instrument -w -e class app.mizune.subs.MlKitRecognizerTest app.mizune.test/androidx.test.runner.AndroidJUnitRunner
 *
 * [readsAVideosPictureTracks] also wants an MKV in the app's external files folder
 * (/sdcard/Android/data/app.mizune/files/pgs-test.mkv) with a Japanese PGS track showing
 * [JAPANESE] and an English one showing [ENGLISH], a line every 3 seconds; it skips itself without.
 */
@RunWith(AndroidJUnit4::class)
class MlKitRecognizerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val synthetic = InstrumentationRegistry.getArguments().getString("syntheticMedia") == "true"
    private val directory get() = if (synthetic) context.filesDir else context.getExternalFilesDir(null)

    @Test
    fun readsAVideosPictureTracks() {
        val video = File(directory, "pgs-test.mkv")
        if (synthetic) check(video.isFile) { "Supply a bilingual pgs-test.mkv" }
        else assumeTrue("no ${video.path}", video.isFile)
        val (_, images) = RandomAccessFile(video, "r").use { MatroskaSubtitleExtractor(it.channel).extractAll() }
        val expected = mapOf("ja" to JAPANESE, "en" to ENGLISH)
        assertEquals(expected.keys, images.mapNotNull { SubtitleFiles.codeForTag(it.language) }.toSet())
        for (image in images) {
            val track = ImageSubtitles.open(image, ::MlKitRecognizer, store = null)
            val lines = track.pictures!!
            val done = CountDownLatch(image.lineCount)
            lines.onRead = { done.countDown() }
            val started = System.nanoTime()
            lines.start()
            assertTrue(done.await(60, TimeUnit.SECONDS))
            report("${track.name}: ${image.lineCount} lines in ${(System.nanoTime() - started) / 1_000_000} ms")
            lines.close()
            val read = track.cues.map { it.text }
            read.forEach { report("  " + it.replace("\n", " / ")) }
            val want = expected.getValue(SubtitleFiles.codeForTag(image.language)!!)
            assertEquals(want.map(::loosely), read.map(::loosely))
        }
    }

    /** Logcat drops this app's info lines on some phones: the readings go to files/ocr-test.txt too. */
    private fun report(line: String) {
        Log.i("MlKitRecognizerTest", line)
        File(directory, "ocr-test.txt").appendText(line + "\n")
    }

    /** Full- and half-width question and exclamation marks look alike drawn small. */
    private fun loosely(text: String) = text.replace('？', '?').replace('！', '!')
    @Test
    fun readsJapanese() = check(*JAPANESE.toTypedArray()) { ImageSubtitles.clean(it, japanese = true) }

    @Test
    fun readsEnglish() = check(*ENGLISH.toTypedArray()) { ImageSubtitles.clean(it, japanese = false) }

    private fun check(vararg lines: String, clean: (String) -> String) {
        MlKitRecognizer().use { recognizer ->
            val misread = lines.mapNotNull { expected ->
                val started = System.nanoTime()
                val read = clean(recognizer.read(picture(expected)))
                report("${(System.nanoTime() - started) / 1_000_000} ms: ${read.replace("\n", " / ")}")
                read.takeIf { loosely(it) != loosely(expected) }
            }
            // drawn with the phone's own font, smaller than most discs': one slip is allowed
            // ("約東" for "約束" and "Il" for "I'll" on the test phone)
            assertTrue("misread: $misread", misread.size <= 1)
        }
    }

    /** [text] drawn white with a black outline on transparent black, turned grey the way PgsDecoder does. */
    private fun picture(text: String): SubtitleImage {
        val rows = text.lines()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 52f; typeface = Typeface.DEFAULT_BOLD }
        val width = rows.maxOf { paint.measureText(it) }.toInt() + 60
        val height = rows.size * 72 + 40
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        rows.forEachIndexed { i, row ->
            val y = 70f + i * 72
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 6f; paint.color = Color.BLACK
            canvas.drawText(row, 30f, y, paint)
            paint.style = Paint.Style.FILL; paint.color = Color.WHITE
            canvas.drawText(row, 30f, y, paint)
        }
        val colors = IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        // as PgsDecoder.draw: brightness over black, inverted, so the outline merges into white
        val pixels = ByteArray(width * height) { i ->
            val c = colors[i]
            val onBlack = Color.red(c) * Color.alpha(c) / 255
            (255 - onBlack).toByte()
        }
        return SubtitleImage(width, height, pixels)
    }

    companion object {
        val JAPANESE = listOf(
            "いつか必ず迎えに行くから",
            "魔法使いの弟子は眠らない",
            "殺された理由を知りたいんだ",
            "葬式には誰も来なかった",
            "滅びの呪文を唱えるな！",
            "「本当に？」\n「ああ、約束する」",
            "明日の朝、駅の前で待ってる",
            "この町の夜は静かすぎる",
        )
        val ENGLISH = listOf(
            "I'll come back for you, I promise.",
            "Where did you put the keys?",
            "It's not what you think, Mr. Hollis!",
            "- Are you coming?\n- In a minute.",
            "I never said I was sorry.",
        )
    }
}
