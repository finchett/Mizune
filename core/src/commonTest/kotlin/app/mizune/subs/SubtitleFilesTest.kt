package app.mizune.subs

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class SubtitleFilesTest {
    private fun track(name: String, language: String?, vararg lines: String) =
        SubtitleTrack(name, language, lines.mapIndexed { i, text -> Cue(i * 2.0, i * 2.0 + 1, text) })

    private val japanese = arrayOf("今日は何を食べたい？", "食べさせられなかった。", "勉強しましょう。", "そうですね、行きましょうか。")
    private val english = arrayOf("What do you want to eat today?", "I couldn't make them eat.", "Let's study.", "Is that what you meant?")

    @Test
    fun sameTitleTextChoicesKeepTheirLanguageWhenTracksChange() {
        val study = track("Dialogue", "jpn", *japanese)
        val translation = track("Dialogue", "eng", *english)
        val tracks = listOf(study, translation)
        val key = translation.choiceKeyIn(tracks)
        assertEquals(translation, SubtitleFiles.savedTrack(tracks, key))
        assertEquals(study, SubtitleFiles.savedTrack(tracks.reversed(), study.choiceKeyIn(tracks)))
        assertEquals(translation, SubtitleFiles.savedTrack(listOf(translation), key))
        assertEquals(null, SubtitleFiles.savedTrack(listOf(study), key))

        // Earlier choices keep their first match. A unique name still uses the old key.
        assertEquals("video/Dialogue", translation.choiceKeyIn(listOf(translation)))
        assertEquals(study, SubtitleFiles.savedTrack(tracks, "video/Dialogue"))
        assertEquals(study, SubtitleFiles.savedTrack(tracks, "Dialogue") { error("Ambiguous choice") })
    }

    @Test
    fun shortFilesWithTheSameNameNeedEvidenceOfBothLanguages() {
        val study = track("Lesson.srt", null, "今日はいい天気ですね。")
        val english = track("Lesson.srt", null, "What do you want to eat?")
        assertTrue(SubtitleFiles.isTranslation(english, study, "ja", "en"))
        assertFalse(SubtitleFiles.isTranslation(english, english, "ja", "en"))
        assertFalse(SubtitleFiles.isTranslation(study, study, "ja", "en"))
        assertFalse(SubtitleFiles.isTranslation(track("Lesson.srt", null, "ABC"), study, "ja", "en"))
        assertFalse(SubtitleFiles.isTranslation(english.copy(language = "fr"), study, "ja", "en"))
        assertFalse(SubtitleFiles.isTranslation(english.copy(name = "Other.srt"), study, "ja", "en"))
    }

    @Test
    fun embeddedEnglishPeeksUnderJapaneseFromAFile() {
        // Japanese beside the video, English (dialogue and signs) inside it
        val file = track("Episode 1.ja.srt", "ja", *japanese)
        val signs = track("Signs & Songs", "eng", *english)
        val dialogue = track("Full Subtitles", "eng", *english, *english)
        val tracks = SubtitleFiles.withEmbedded(listOf(file), listOf(signs, dialogue))
        assertEquals(listOf(file, signs, dialogue), tracks)

        val primary = SubtitleFiles.pickPrimary(tracks, "ja")
        assertEquals(file, primary)
        assertEquals(dialogue, SubtitleFiles.pickSecondary(tracks, primary, "en"))
    }

    @Test
    fun aFileWinsForItsLanguage() {
        // the file is there on purpose, even when the video's own Japanese track is fuller
        val file = track("Episode 1.srt", null, *japanese)
        val embedded = track("Track 3", "jpn", *japanese, *japanese)
        val english = track("Track 4", "eng", *english)
        val tracks = SubtitleFiles.withEmbedded(listOf(file), listOf(embedded, english))
        assertEquals(listOf(file, english), tracks)
        assertEquals(file, SubtitleFiles.pickPrimary(tracks, "ja"))
    }
}
