package app.mizune.player

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mizune.Prefs
import app.mizune.subs.Cue
import app.mizune.subs.SubtitleTrack
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutomaticTranslationTest {
    @Test
    fun reopeningAfterRemovalExcludesTheSavedStudyTrackFromTranslation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("translation-test-$name", mode)
        })
        val video = "file:///test/Lesson.mkv"
        val japanese = SubtitleTrack("Lesson.ja.srt", "ja", listOf(Cue(0.0, 3.0, "こんにちは。")))
        val english = SubtitleTrack("Lesson.en.srt", "en", listOf(Cue(0.0, 3.0, "Hello.")))
        fun open() = PlayerSession(context, prefs, video, "Lesson.mkv").apply {
            setTracks(listOf(japanese, english), japanese, english)
        }

        val session = open()
        try {
            session.selectPrimary(english)
            val extra = session.addChosen(english.copy(name = "Extra.en.srt"), asTranslation = true)
            session.removeChosen(extra.name)
            assertNull(session.secondary.value)
        } finally {
            session.release()
        }
        val reopened = open()
        try {
            assertSame(english, reopened.primary.value)
            assertNull(reopened.secondary.value)
        } finally {
            reopened.release()
            prefs.clearTrackChoice(video, "primary")
            prefs.clearTrackChoice(video, "secondary")
        }
    }
}
