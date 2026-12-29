package app.mizune.desktop

import app.mizune.desktop.mpv.MpvLib
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.subs.Cue
import app.mizune.subs.SubtitleTrack
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.util.prefs.Preferences

class AutomaticTranslationTest {
    private val english = SubtitleTrack("Lesson.en.srt", "en", listOf(Cue(0.0, 3.0, "Hello.")))
    private val japanese = SubtitleTrack("Lesson.ja.srt", "ja", listOf(Cue(0.0, 3.0, "こんにちは。")))

    private fun withSession(block: PlayerSession.(Settings) -> Unit) {
        assumeTrue("no libmpv here", runCatching { MpvLib.INSTANCE }.isSuccess)
        val dir = Files.createTempDirectory("mizune-translation").toFile()
        val video = dir.resolve("Lesson.mkv")
        javaClass.getResourceAsStream("/episode.mkv")!!.use { video.writeBytes(it.readBytes()) }
        val node = "app/${dir.name}"
        val settings = Settings(node)
        val player = MpvPlayer()
        player.property("ao", "null")
        val session = PlayerSession(settings, player, LocalVideo(video))
        try {
            session.block(settings)
        } finally {
            session.close()
            player.destroy()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test
    fun englishMovesBetweenStudyAndTranslationWhenJapaneseIsAddedAndRemoved() = withSession { settings ->
        setTracks(listOf(english))
        assertSame(english, primary.value)
        assertNull(secondary.value)

        val study = addChosen(japanese)
        assertSame(study, primary.value)
        assertSame(english, secondary.value)
        assertNull(settings.trackChoice(timingKey, "secondary"))

        removeChosen(study.name)
        assertSame(english, primary.value)
        assertNull(secondary.value)
        assertNull(settings.trackChoice(timingKey, "secondary"))
    }

    @Test
    fun aTranslationPickedByHandOrNoneStaysSelected() = withSession {
        val french = SubtitleTrack("Lesson.fr.srt", "fr", listOf(Cue(0.0, 3.0, "Bonjour.")))
        setTracks(listOf(english, french))
        selectSecondary(french)
        val study = addChosen(japanese)
        assertSame(french, secondary.value)
        removeChosen(study.name)
        assertSame(french, secondary.value)

        selectSecondary(null)
        addChosen(japanese)
        assertNull(secondary.value)
    }
}
