package app.mizune.desktop

import app.mizune.desktop.mpv.MpvLib
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.subs.Cue
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.sync.SubtitleSync
import app.mizune.subs.sync.TrackTimings
import org.junit.Assert.assertEquals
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

    private fun withSession(block: PlayerSession.(Settings, TrackTimings) -> Unit) {
        assumeTrue("no libmpv here", runCatching { MpvLib.INSTANCE }.isSuccess)
        val dir = Files.createTempDirectory("mizune-translation").toFile()
        val video = dir.resolve("Lesson.mkv")
        javaClass.getResourceAsStream("/episode.mkv")!!.use { video.writeBytes(it.readBytes()) }
        val node = "app/${dir.name}"
        val settings = Settings(node)
        val player = MpvPlayer()
        player.property("ao", "null")
        val timings = TrackTimings(dir.resolve("timings"))
        val session = PlayerSession(settings, player, LocalVideo(video), timings = timings)
        try {
            session.block(settings, timings)
        } finally {
            session.close()
            player.destroy()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test
    fun englishMovesBetweenStudyAndTranslationWhenJapaneseIsAddedAndRemoved() = withSession { settings, _ ->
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
    fun aTranslationPickedByHandOrNoneStaysSelected() = withSession { _, _ ->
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
    fun removingAnAddedTranslationRestoresAutomaticSelection() = withSession { settings, _ ->
        setTracks(listOf(english))
        val extra = addChosen(english.copy(name = "Extra.en.srt"))
        assertSame(extra, secondary.value)
        removeChosen(extra.name)
        assertNull(settings.trackChoice(timingKey, "secondary"))
        assertNull(secondary.value)
        addChosen(japanese)
        assertSame(english, secondary.value)
    }

    @Test
    fun choosingTheStudyFileForTranslationClearsItsStudyChoice() = withSession { settings, _ ->
        setTracks(listOf(japanese))
        addChosen(english, asTranslation = false)
        val translation = addChosen(english.copy(), asTranslation = true)
        assertSame(japanese, primary.value)
        assertSame(translation, secondary.value)
        assertNull(settings.trackChoice(timingKey, "primary"))

        setTracks(listOf(translation.copy(), japanese))
        assertEquals(japanese, primary.value)
        assertEquals(translation, secondary.value)
        setTracks(listOf(translation.copy()))
        assertNull(primary.value)
        assertEquals(translation, secondary.value)
    }

    @Test
    fun bothManualChoicesSurviveReorderedTracksWithTheSameTitle() = withSession { _, _ ->
        val study = japanese.copy(name = "Dialogue")
        val translation = english.copy(name = "Dialogue")
        setTracks(listOf(study, translation))
        selectPrimary(study)
        selectSecondary(translation)
        setTracks(listOf(translation, study))
        assertSame(study, primary.value)
        assertSame(translation, secondary.value)
        setTracks(listOf(study, translation))
        assertSame(study, primary.value)
        assertSame(translation, secondary.value)
    }

    @Test
    fun pickingTheSameFileForStudyDoesNotTranslateItWithItself() = withSession { _, _ ->
        setTracks(listOf(japanese))
        addChosen(english, asTranslation = true)
        val study = addChosen(english.copy(), asTranslation = false)
        assertNull(secondary.value)
        assertSame(tracks.value.first(), primary.value)
        assertSame(primary.value, study)

        setTracks(listOf(study.copy(), japanese))
        assertSame(tracks.value.first(), primary.value)
        assertNull(secondary.value)
    }

    @Test
    fun replacementKeepsItsOwnTimingWhenItMatchesACorrectedTranslation() = withSession { settings, timings ->
        setTracks(listOf(japanese))
        val first = addChosen(english, asTranslation = true)
        val key = settings.trackChoice(timingKey, "secondary")!!
        timings.set(timingKey, key, SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 2.0))))
        val corrected = retime(first)
        timings.clear(timingKey, key)

        val replacement = addChosen(corrected.copy(), asTranslation = true)
        assertSame(secondary.value, replacement)
        assertEquals(2.0, original(replacement).cues.single().start, 0.001)
        timings.set(timingKey, key, SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 1.0))))
        assertEquals(3.0, retime(replacement).cues.single().start, 0.001)
    }

    @Test
    fun aMissingTranslationFallsBackUntilTheFileReturns() = withSession { settings, _ ->
        setTracks(listOf(english, french))
        selectSecondary(french)
        val saved = settings.trackChoice(timingKey, "secondary")
        setTracks(listOf(english))
        assertNull(secondary.value)
        val study = addChosen(japanese)
        assertSame(english, secondary.value)
        assertEquals(saved, settings.trackChoice(timingKey, "secondary"))
        setTracks(listOf(study, english, french))
        assertSame(french, secondary.value)
    }

    @Test
    fun removingAFallbackKeepsTheMissingChoice() = withSession { settings, _ ->
        setTracks(listOf(japanese, french))
        val fallback = addChosen(english)
        selectSecondary(french)
        val saved = settings.trackChoice(timingKey, "secondary")
        setTracks(listOf(japanese, fallback))
        assertSame(fallback, secondary.value)
        removeChosen(fallback.name)
        assertNull(secondary.value)
        assertEquals(saved, settings.trackChoice(timingKey, "secondary"))
        setTracks(listOf(japanese, french))
        assertSame(french, secondary.value)
    }

    @Test
    fun choosingNoneDuringAutomaticSelectionKeepsTranslationOff() = chooseDuringSearch(null)

    @Test
    fun choosingFrenchDuringAutomaticSelectionKeepsFrench() = chooseDuringSearch(french)

    private fun chooseDuringSearch(choice: SubtitleTrack?) = withSession { _, _ ->
        duringSearch { selectSecondary(choice) }
        assertSame(choice, secondary.value)
        setTracks(tracks.value)
        assertSame(choice, secondary.value)
    }

    @Test
    fun liningUpEnglishDuringAutomaticSelectionKeepsTheCorrection() = changeTimingDuringSearch(undo = false)

    @Test
    fun undoingTimingDuringAutomaticSelectionKeepsTheOriginal() = changeTimingDuringSearch(undo = true)

    private fun changeTimingDuringSearch(undo: Boolean) = withSession { _, timings ->
        fun shift() = timings.set(timingKey, english.name, SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 2.0))))
        if (undo) shift()
        duringSearch {
            if (undo) timings.clear(timingKey, english.name) else shift()
            retime(primary.value!!)
        }
        assertSame(tracks.value.single { it.name == english.name }, secondary.value)
        assertEquals(if (undo) 0.0 else 2.0, secondary.value!!.cues.single().start, 0.001)
    }

    private fun PlayerSession.duringSearch(change: () -> Unit) {
        val reading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val result = FutureTask { addChosen(japanese) }
        val search = Thread(result)
        // Pause while checking Spanish so the player can replace the English cues during the search.
        val spanish = listOf(Cue(0.0, 3.0, "Hola."))
        val cues = object : AbstractList<Cue>() {
            override val size = spanish.size
            override fun get(index: Int): Cue {
                if (Thread.currentThread() === search) {
                    reading.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                }
                return spanish[index]
            }
        }
        setTracks(listOf(english, french, SubtitleTrack("Lesson.es.srt", "es", cues)))
        search.start()
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            change()
        } finally {
            resume.countDown()
            result.get(5, TimeUnit.SECONDS)
        }
    }
}
