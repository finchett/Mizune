package app.mizune.desktop

import app.mizune.desktop.mpv.MpvLib
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.subs.Cue
import app.mizune.subs.SubtitleTrack
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences

class AutomaticTranslationTest {
    private val english = SubtitleTrack("Lesson.en.srt", "en", listOf(Cue(0.0, 3.0, "Hello.")))
    private val japanese = SubtitleTrack("Lesson.ja.srt", "ja", listOf(Cue(0.0, 3.0, "こんにちは。")))
    private val french = SubtitleTrack("Lesson.fr.srt", "fr", listOf(Cue(0.0, 3.0, "Bonjour.")))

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

    @Test
    fun choosingNoneDuringAutomaticSelectionKeepsTranslationOff() = chooseDuringSearch(null)

    @Test
    fun choosingFrenchDuringAutomaticSelectionKeepsFrench() = chooseDuringSearch(french)

    private fun chooseDuringSearch(choice: SubtitleTrack?) = withSession {
        val reading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val result = FutureTask { addChosen(japanese) }
        val search = Thread(result)
        // Pause the search while it checks the language of the fallback study track.
        val cues = object : AbstractList<Cue>() {
            override val size = english.cues.size
            override fun get(index: Int): Cue {
                if (Thread.currentThread() === search) {
                    reading.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                }
                return english.cues[index]
            }
        }
        setTracks(listOf(english.copy(cues = cues), french))
        search.start()
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            selectSecondary(choice)
        } finally {
            resume.countDown()
            result.get(5, TimeUnit.SECONDS)
        }
        assertSame(choice, secondary.value)
        setTracks(tracks.value)
        assertSame(choice, secondary.value)
    }
}
