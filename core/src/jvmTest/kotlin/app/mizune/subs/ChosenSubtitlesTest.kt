package app.mizune.subs

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChosenSubtitlesTest {
    private val folder = Files.createTempDirectory("chosen").toFile().apply { deleteOnExit() }
    private val chosen = ChosenSubtitles(folder)
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nこんにちは\n".toByteArray()

    @Test
    fun keepsEachVideosFilesApart() {
        chosen.add("/videos/one.mkv", "anything.ja.srt", srt)
        chosen.add("/videos/two.mkv", "other.srt", srt)
        assertEquals(listOf("anything.ja.srt"), chosen.files("/videos/one.mkv").map { it.name })
        val track = chosen.tracks("/videos/one.mkv", listOf("ja")).single()
        assertEquals("anything.ja.srt", track.name)
        assertEquals("ja", track.language)
        assertEquals("こんにちは", track.cues.single().text)
    }

    @Test
    fun aFileOfTheSameNameReplacesTheOneBefore() {
        chosen.add("v", "a.srt", srt)
        chosen.add("v", "b.srt", srt)
        chosen.add("v", "a.srt", "1\n00:00:01,000 --> 00:00:02,000\nまた\n".toByteArray())
        assertEquals(listOf("b.srt", "a.srt"), chosen.files("v").map { it.name })
        chosen.remove("v", "b.srt")
        assertEquals(listOf("a.srt"), chosen.files("v").map { it.name })
    }

    @Test
    fun sameNameInAnotherLanguageKeepsBothCopiesAndReplacesOnlyItsOwn() {
        val spanish = "1\n00:00:01,000 --> 00:00:02,000\n¿Qué es esto?\n".toByteArray()
        val replacement = "1\n00:00:01,000 --> 00:00:02,000\n¿Qué es eso?\n".toByteArray()
        chosen.add("v", "Episode.srt", srt)
        chosen.add("v", "Episode.srt", spanish)
        chosen.add("v", "Episode.srt", replacement)
        val tracks = chosen.tracks("v", listOf("ja", "es"))
        assertEquals(listOf("Episode.srt", "Episode.es.srt"), tracks.map { it.name })
        assertEquals(listOf("こんにちは", "¿Qué es eso?"), tracks.map { it.cues.single().text })
        chosen.remove("v", "Episode.es.srt")
        assertEquals("Episode.srt", chosen.files("v").single().name)
    }

    @Test
    fun rememberingThatSourcesWereLookedThroughIsntAFile() {
        assertFalse(chosen.looked("v"))
        chosen.markLooked("v")
        assertTrue(chosen.looked("v"))
        assertEquals(emptyList(), chosen.files("v"))
    }

    @Test
    fun longReleaseNamesKeepTheLanguageWhenShortened() {
        val release = "Harbour".repeat(24)
        chosen.add("v", "$release.ja.srt", srt)
        chosen.add("v", "$release.en.srt", srt)
        assertEquals(listOf("ja", "en"), chosen.tracks("v", listOf("ja", "en")).map { it.language })
    }

    @Test
    fun aNameFromElsewhereCantLeaveTheFolder() {
        assertEquals("_.._etc_passwd.srt", ChosenSubtitles.safeName("../../etc/passwd.srt"))
        assertEquals("Show_ 01.srt", ChosenSubtitles.safeName("Show: 01.srt"))
        chosen.add("v", "../escape.srt", srt)
        assertEquals(listOf("_escape.srt"), chosen.files("v").map { it.name })
    }
}
