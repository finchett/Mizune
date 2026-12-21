package app.mizune.subs.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShowsAndFilesTest {
    private val base = "https://subtitles.example/api"

    @Test
    fun findsTheApiFromTheAddressGiven() {
        assertEquals("https://subtitles.example/api", ShowsAndFiles.apiBase("https://subtitles.example"))
        assertEquals("https://subtitles.example/api", ShowsAndFiles.apiBase(" https://subtitles.example/ "))
        assertEquals("https://subtitles.example/api", ShowsAndFiles.apiBase("https://subtitles.example/api/"))
        assertEquals("https://subtitles.example/api", ShowsAndFiles.apiBase("subtitles.example"))
        assertEquals("http://192.168.1.4:8080/subs/api", ShowsAndFiles.apiBase("http://192.168.1.4:8080/subs"))
        assertEquals("https://subtitles.example/api", ShowsAndFiles.apiBase("https://subtitles.example/?from=home"))
        assertNull(ShowsAndFiles.apiBase(""))
        assertNull(ShowsAndFiles.apiBase("ftp://subtitles.example"))
        assertNull(ShowsAndFiles.apiBase("not an address"))
    }

    @Test
    fun asksForAShowByNameAndItsFiles() {
        assertEquals(
            "$base/entries/search?query=The%20Quiet%20Harbour%3A%20Tide%20%26%20Lantern",
            ShowsAndFiles.searchUrl(base, " The Quiet Harbour: Tide & Lantern "),
        )
        assertEquals("$base/entries/search?query=%E9%9D%99%E3%81%8B%E3%81%AA%E6%B8%AF", ShowsAndFiles.searchUrl(base, "静かな港"))
        assertEquals("$base/entries/812/files", ShowsAndFiles.filesUrl(base, 812))
    }

    @Test
    fun readsTheShowsInASearchAnswer() {
        val json = """
            [{"id":812,"name":"Shizuka na Minato","english_name":"The Quiet Harbour","japanese_name":"静かな港",
              "flags":{"anime":true,"movie":false},"last_modified":"2026-01-02T03:04:05Z","notes":null},
             {"id":813,"name":"Shizuka na Minato Movie","english_name":null,"flags":{"movie":true},"last_modified":"2026-01-02T03:04:05Z"},
             {"name":"no id"}, 7]
        """.trimIndent()
        assertEquals(
            listOf(
                ShowsAndFiles.Entry(812, "Shizuka na Minato", "The Quiet Harbour", "静かな港"),
                ShowsAndFiles.Entry(813, "Shizuka na Minato Movie", movie = true),
            ),
            ShowsAndFiles.parseEntries(json),
        )
        assertEquals(emptyList(), ShowsAndFiles.parseEntries("""{"error":"unauthorized","code":7}"""))
        assertEquals(emptyList(), ShowsAndFiles.parseEntries("not json"))
    }

    @Test
    fun readsTheFilesOfAShow() {
        val json = """
            [{"url":"https://subtitles.example/entry/812/download/Minato.S01E09.ja.srt","name":"Minato.S01E09.ja.srt","size":31234},
             {"url":"https://subtitles.example/entry/812/download/pack.zip","name":"","size":900000},
             {"name":"no url"}]
        """.trimIndent()
        assertEquals(
            listOf(
                ShowsAndFiles.File("Minato.S01E09.ja.srt", "https://subtitles.example/entry/812/download/Minato.S01E09.ja.srt", 31234),
                ShowsAndFiles.File("pack.zip", "https://subtitles.example/entry/812/download/pack.zip", 900000),
            ),
            ShowsAndFiles.parseFiles(json),
        )
    }

    @Test
    fun aFirstSeasonTakesTheShowNamedWithoutASeason() {
        val second = ShowsAndFiles.Entry(2, "Shizuka na Minato 2nd Season", "The Quiet Harbour Season 2")
        val first = ShowsAndFiles.Entry(1, "Shizuka na Minato", "The Quiet Harbour")
        val other = ShowsAndFiles.Entry(3, "Minato no Uta", "Harbour Song")
        assertEquals(listOf(first, other, second), ShowsAndFiles.rankEntries(listOf(second, other, first), "The Quiet Harbour", 1))
        assertEquals(listOf(second, first, other), ShowsAndFiles.rankEntries(listOf(first, other, second), "The Quiet Harbour", 2))
        // no season given: the name that is the title, then the source's own order
        assertEquals(listOf(first, second, other), ShowsAndFiles.rankEntries(listOf(second, other, first), "the quiet harbour!", null))
    }

    @Test
    fun plainTextFilesComeFirstAndArchivesComeLast() {
        val styled = ShowsAndFiles.File("[Group] Minato - 09 (BD).ass", "a")
        val plain = ShowsAndFiles.File("Minato.S01E09.WEBRip.ja.srt", "b")
        val pack = ShowsAndFiles.File("Minato.S01.zip", "d")
        val picture = ShowsAndFiles.File("Minato.S01E09.sup", "e")
        val web = ShowsAndFiles.File("Minato.S01E09.ja.vtt", "f")
        assertEquals(listOf(plain, web, styled, pack), ShowsAndFiles.rankFiles(listOf(styled, pack, plain, picture, web)))
    }

    @Test
    fun subtitlesThatRunPastTheEndOrStopFarShortDoNotFit() {
        assertTrue(ShowsAndFiles.fits(lastLineEnd = 1410.0, duration = 1496.0))
        assertTrue(ShowsAndFiles.fits(lastLineEnd = 1500.0, duration = 1496.0))
        assertFalse(ShowsAndFiles.fits(lastLineEnd = 1560.0, duration = 1496.0))
        assertFalse(ShowsAndFiles.fits(lastLineEnd = 700.0, duration = 1496.0))
        // the video's length isn't known yet
        assertTrue(ShowsAndFiles.fits(lastLineEnd = 1560.0, duration = 0.0))
    }

    @Test
    fun searchesAgainWithTheNameWrittenOtherWays() {
        assertEquals(
            listOf(
                "The Quiet Harbour: Keeper's Tide",
                "The Quiet Harbour: Keeper’s Tide",
                "The Quiet Harbour Keeper s Tide",
                "The Quiet Harbour",
            ),
            ShowsAndFiles.searchQueries(" The Quiet Harbour: Keeper's Tide "),
        )
        assertEquals(listOf("静かな港"), ShowsAndFiles.searchQueries("静かな港"))
        // a hyphen inside a name isn't where a subtitle starts
        assertEquals(listOf("Tide-Lantern", "Tide Lantern"), ShowsAndFiles.searchQueries("Tide-Lantern"))
    }

    @Test
    fun readsTheEpisodeInAFileName() {
        assertEquals(9, ShowsAndFiles.episodeInFileName("静かな港.S01E09.灯台守.WEBRip.ja.srt"))
        assertEquals(9, ShowsAndFiles.episodeInFileName("Shizuka na Minato - 09 「灯台守」 (TV 1920x1080 x264 AAC).srt"))
        assertEquals(9, ShowsAndFiles.episodeInFileName("[Group] Shizuka na Minato [09][Web].ass"))
        assertEquals(21, ShowsAndFiles.episodeInFileName("[Group] Shizuka na Minato - 21 (1080p) [CD26CDE9]_ja.srt"))
        assertEquals(9, ShowsAndFiles.episodeInFileName("[group-timed]-shizuka-na-minato-S1E09.srt"))
        assertEquals(12, ShowsAndFiles.episodeInFileName("静かな港 第12話.srt"))
        assertEquals(null, ShowsAndFiles.episodeInFileName("Shizuka na Minato - Special (TV 1920x1080 x264 AAC).srt"))
    }

    @Test
    fun picksTheEpisodesFilesFromAllOfAShows() {
        val nine = ShowsAndFiles.File("Shizuka na Minato - 09 (TV).srt", "a")
        val ten = ShowsAndFiles.File("Shizuka na Minato - 10 (TV).srt", "b")
        val ninth = ShowsAndFiles.File("静かな港.S01E09.WEBRip.ja.srt", "c")
        assertEquals(listOf(nine, ninth), ShowsAndFiles.filesForEpisode(listOf(nine, ten, ninth), 9))
    }
}
