package app.mizune.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.dictionary.Definition
import app.mizune.dictionary.LookupResult
import app.mizune.dictionary.TermEntry
import app.mizune.library.RecentVideos
import app.mizune.media.AudioTrack
import app.mizune.servers.Opening
import app.mizune.subs.Cue
import app.mizune.subs.SubtitleTrack
import app.mizune.ui.ActiveLookup
import app.mizune.ui.AppTheme
import app.mizune.ui.InterfaceLanguage
import app.mizune.ui.audioTitle
import app.mizune.ui.displayMessage
import app.mizune.ui.episodeLabel
import app.mizune.ui.libraryContents
import app.mizune.ui.namesEpisode
import app.mizune.ui.trackDetail
import app.mizune.ui.trackTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PlayerLanguageTest {
    @Test fun translatingTheLibraryPreservesTitlesAndTheServersOwnMessage() {
        val previous = InterfaceLanguage.current
        try {
            val files = listOf("Show.S01E01.Blue.Sky.mkv", "Show.S01E02.Red.Flag.mkv")
            val refusal = Opening.Failed.Refused("Server {1}", "Please sign in.")
            InterfaceLanguage.current = "es"
            val title = RecentVideos.title(files.first(), files, true, ::episodeLabel)
            assertEquals("Episodio 1 · Blue Sky", title)
            assertTrue(namesEpisode(title))
            assertEquals("1 carpeta · 2 vídeos", libraryContents(1, 2))
            assertEquals("Server {1} no pudo reproducir este vídeo. Please sign in.", refusal.displayMessage())
            InterfaceLanguage.current = "en"
            assertEquals("Server {1} wouldn't play this video: Please sign in.", refusal.displayMessage())
        } finally {
            InterfaceLanguage.current = previous
        }
    }

    @Test fun localisedTrackLabelsLeaveTheNameAndSelectionAlone() {
        val previous = InterfaceLanguage.current
        try {
            val track = SubtitleTrack("Dialogue (es)", "es-MX", listOf(Cue(0.0, 1.0, "Hola")))
            val added = track.copy(chosen = true)
            val tracks = listOf(track, added)
            val key = added.choiceKey
            InterfaceLanguage.current = "es"
            assertEquals("Español · 1 línea", track.trackDetail())
            assertEquals("Dialogue (añadido)", added.trackTitle(tracks))
            assertEquals("Japonés", AudioTrack(1, "jpn", null, null).audioTitle())
            InterfaceLanguage.current = "en"
            assertEquals("Dialogue (added)", added.trackTitle(tracks))
            assertEquals("Spanish · 1 line", track.trackDetail())
            assertEquals(key, added.choiceKey)
        } finally {
            InterfaceLanguage.current = previous
        }
    }

    @Test fun changingTheInterfaceUpdatesActionsAndWordMarksButLeavesTheGlossAlone() {
        val previous = InterfaceLanguage.current
        try {
            InterfaceLanguage.current = "en"
            val entry = TermEntry(
                "食べる", "たべる", 3, emptyList(),
                listOf(Definition("JMdict (Spanish)", """["comer"]""", "v1", "⭐")),
                emptyList(), emptyList(),
            )
            val lookup = ActiveLookup(0, "食べた", 0, LookupResult("食べた", 0, 3, listOf(entry)))
            runDesktopComposeUiTest(width = 340, height = 260) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        SimpleEntry(lookup, null, null, true, null, { _, inDeck ->
                            SaveWordButton(false, inDeck, true, null, {}, {})
                        })
                    }
                }
                onNodeWithContentDescription("Common word").assertExists()
                onNodeWithText("comer").assertExists()
                InterfaceLanguage.current = "es"
                onNodeWithContentDescription("Palabra frecuente").assertExists()
                onNodeWithText("Guardar palabra").assertExists()
                onNodeWithText("comer").assertExists()
            }
        } finally {
            InterfaceLanguage.current = previous
        }
    }
}
