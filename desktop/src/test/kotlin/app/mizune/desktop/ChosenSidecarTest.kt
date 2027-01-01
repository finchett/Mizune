package app.mizune.desktop

import app.mizune.desktop.mpv.MpvLib
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.servers.MemoryServerSecrets
import app.mizune.subs.shortNameIn
import app.mizune.subs.sync.SubtitleSync
import app.mizune.subs.sync.TrackTimings
import java.nio.file.Files
import java.util.prefs.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opens the bundled test episode with a sidecar, then adds a file of the same name. */
class ChosenSidecarTest {
    private val name = "Lesson.ja.srt"
    private fun srt(text: String) = "1\n00:00:01,000 --> 00:00:04,000\n$text\n".toByteArray()

    private fun withVideo(sidecarName: String = name, block: (DesktopApp, PlayerSession) -> Unit) {
        val loaded = runCatching { MpvLib.INSTANCE }
        if (System.getenv("MIZUNE_TEST_MPV") == null) assumeTrue("no libmpv here", loaded.isSuccess)
        loaded.getOrThrow()
        val dir = Files.createTempDirectory("mizune-sidecar").toFile()
        val node = "app/" + dir.name
        val settings = Settings(node).apply { updateAnkiUrl("http://127.0.0.1:8766") }
        val app = DesktopApp(dir, dir.resolve("cache"), settings, serverSecrets = MemoryServerSecrets())
        val file = dir.resolve("Lesson.mkv")
        javaClass.getResourceAsStream("/episode.mkv")!!.use { file.writeBytes(it.readBytes()) }
        dir.resolve(sidecarName).writeBytes(srt("今日はいい天気ですね。"))
        val player = MpvPlayer()
        player.property("ao", "null")
        val session = app.session(player, LocalVideo(file))
        try {
            session.setTracks(app.loadSubtitles(session.video))
            block(app, session)
        } finally {
            session.close()
            player.destroy()
            app.close()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test fun removingAnIdenticalCopyLeavesTheOriginalPlaying() = withVideo { app, session ->
        val sidecar = session.tracks.value.single()
        val copy = app.subtitleSources.choose(session.timingKey, name, app.dataDir.resolve(name).readBytes())!!
        session.addChosen(copy)
        assertSame(copy, session.primary.value)
        assertEquals(listOf("$name (added)", name), session.tracks.value.map { it.shortNameIn(session.tracks.value) })
        session.removeChosen(name)
        app.subtitleSources.unchoose(session.timingKey, name)
        assertSame(sidecar, session.tracks.value.single())
        assertSame(sidecar, session.primary.value)
        assertEquals(listOf(sidecar), app.loadSubtitles(session.video))
    }

    @Test fun earlierFilenameChoiceKeepsTheFirstTrackAndItsTiming() = withVideo { app, session ->
        val key = session.timingKey
        app.subtitleSources.chosen.add(key, name, srt("選んだ字幕"))
        app.subtitleSources.timings.set(key, name, SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, 2.0))))
        app.settings.setTrackChoice(key, "primary", name)
        session.setTracks(app.loadSubtitles(session.video))
        val line = session.primary.value!!.cues.single()
        assertEquals("選んだ字幕", line.text)
        assertEquals(3.0, line.start, 0.001)
        assertEquals(name, app.settings.trackChoice(key, "primary"))
    }

    @Test fun sameNameStudyAndTranslationFromDifferentFoldersSurviveReload() = withVideo { app, session ->
        val key = session.timingKey
        val sources = app.subtitleSources
        app.settings.updatePeekLanguage("es")
        val study = session.addChosen(sources.choose(key, "Shared.srt", srt("一緒に行こう。"))!!)
        val translation = session.addChosen(sources.choose(key, "Shared.srt", srt("¿Qué es esto?"))!!)
        assertSame(study, session.primary.value)
        assertSame(translation, session.secondary.value)
        session.setTracks(app.loadSubtitles(session.video))
        assertEquals(study, session.primary.value)
        assertEquals(translation, session.secondary.value)
        assertEquals(listOf("Shared.srt", "Shared.es.srt"), session.chosen.value)
    }

    @Test fun addingATranslationKeepsAnEarlierStudyChoiceAfterReload() = withVideo("Lesson.srt") { app, session ->
        val key = session.timingKey
        val name = session.primary.value!!.name
        app.settings.setTrackChoice(key, "primary", name)
        session.setTracks(app.loadSubtitles(session.video))
        val study = session.primary.value!!
        assertEquals(study.choiceKey, app.settings.trackChoice(key, "primary"))
        addTranslationAndReload(app, session)
    }

    @Test fun addingATranslationKeepsTheAutomaticStudyTrackAfterReload() = withVideo("Lesson.srt") { app, session ->
        addTranslationAndReload(app, session)
        assertNull(app.settings.trackChoice(session.timingKey, "primary"))
    }

    @Test fun addingATranslationPreservesAMissingStudyChoice() = withVideo("Lesson.srt") { app, session ->
        val missing = "video/Lesson.ja.srt"
        app.settings.setTrackChoice(session.timingKey, "primary", missing)
        session.setTracks(app.loadSubtitles(session.video))
        addTranslationAndReload(app, session)
        assertEquals(missing, app.settings.trackChoice(session.timingKey, "primary"))
    }

    private fun addTranslationAndReload(app: DesktopApp, session: PlayerSession) {
        val study = session.primary.value!!
        val translation = app.subtitleSources.choose(session.timingKey, study.name, srt("The weather is lovely today."))!!
        session.addChosen(translation)
        assertEquals(study, session.primary.value)
        assertSame(translation, session.secondary.value)
        session.setTracks(app.loadSubtitles(session.video))
        assertEquals(study, session.primary.value)
        assertEquals(translation, session.secondary.value)
    }

    @Test fun addingAStudyTrackKeepsAnEarlierTranslationChoiceAfterReload() = withVideo { app, session ->
        val key = session.timingKey
        val english = "Lesson.srt"
        app.dataDir.resolve(english).writeBytes(srt("Lovely weather today."))
        app.settings.setTrackChoice(key, "secondary", english)
        session.setTracks(app.loadSubtitles(session.video))
        val translation = session.secondary.value!!
        assertEquals(translation.choiceKey, app.settings.trackChoice(key, "secondary"))

        val study = app.subtitleSources.choose(key, english, srt("今日はいい天気ですね。"))!!
        session.addChosen(study, asTranslation = false)
        session.setTracks(app.loadSubtitles(session.video))
        assertEquals(study, session.primary.value)
        assertEquals(translation, session.secondary.value)
    }

    @Test fun existingCopiesLoadEvenWhenTimingCannotBeSaved() = withVideo { app, session ->
        app.subtitleSources.chosen.add(session.timingKey, name, srt("選んだ字幕"))
        app.dataDir.resolve("track-timings").writeText("Not a directory")
        session.setTracks(app.loadSubtitles(session.video))
        assertEquals(listOf(name), session.chosen.value)
        assertEquals("選んだ字幕", session.primary.value!!.cues.single().text)
    }

    @Test fun replacementAndReloadKeepTheSidecarsSelectionAndTiming() = withVideo { app, session ->
        val sources = app.subtitleSources
        val key = session.timingKey
        fun shift(seconds: Double) = SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, seconds)))
        sources.timings.set(key, name, shift(1.0))
        session.addChosen(sources.choose(key, name, srt("一回目"))!!)
        val copy = session.addChosen(sources.choose(key, name, srt("二回目"))!!)
        sources.timings.set(key, copy.key, shift(3.0))
        session.setTracks(app.loadSubtitles(session.video))
        assertEquals("二回目", session.primary.value!!.cues.single().text)
        assertEquals(4.0, session.primary.value!!.cues.single().start, 0.001)
        assertEquals(listOf(name), session.chosen.value)
        val sidecar = session.tracks.value.single { !it.chosen }
        session.selectPrimary(sidecar)
        session.setTracks(app.loadSubtitles(session.video))
        assertFalse(session.primary.value!!.chosen)
        session.removeChosen(name)
        sources.unchoose(key, name)
        assertTrue(session.chosen.value.isEmpty())
        assertEquals(2.0, session.primary.value!!.cues.single().start, 0.001)
        assertEquals(TrackTimings.Timing.NotTried, sources.timings.get(key, copy.key))
        assertEquals(sidecar, sources.timings.timed(key, app.loadSubtitles(session.video).single()))
    }
}
