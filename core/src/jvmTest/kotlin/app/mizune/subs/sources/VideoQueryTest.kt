package app.mizune.subs.sources

import app.mizune.servers.ItemType
import app.mizune.servers.ServerItem
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoQueryTest {
    @Test
    fun aFilesShowIsItsFolderAndItsEpisodeIsInItsName() {
        val names = listOf("[Group] The Quiet Harbour - 01 [1080p].mkv", "[Group] The Quiet Harbour - 02 [1080p].mkv")
        assertEquals(
            VideoQuery("The Quiet Harbour", episode = 2),
            VideoQuery.local(names[1], listOf("The Quiet Harbour (2024)"), names),
        )
    }

    @Test
    fun aSeasonsFolderSaysTheSeasonAndTheFolderAboveItTheShow() {
        val names = listOf("Episode 1.mkv", "Episode 2.mkv")
        assertEquals(
            VideoQuery("The Quiet Harbour", season = 2, episode = 1),
            VideoQuery.local(names[0], listOf("Season 2", "The Quiet Harbour"), names),
        )
        // a season in the show's own folder name
        assertEquals(
            VideoQuery("The Quiet Harbour", season = 2, episode = 2),
            VideoQuery.local(names[1], listOf("The Quiet Harbour S2"), names),
        )
    }

    @Test
    fun aVideoOutsideAnyFolderIsNamedByItsFile() {
        assertEquals(
            VideoQuery("The Quiet Harbour", season = 1, episode = 9),
            VideoQuery.local("The.Quiet.Harbour.S01E09.1080p.WEB.mkv", emptyList(), listOf("The.Quiet.Harbour.S01E09.1080p.WEB.mkv")),
        )
        // alone, with no number: a film
        assertEquals(
            VideoQuery("Lantern Night", movie = true),
            VideoQuery.local("Lantern Night (2019) [1080p].mkv", emptyList(), emptyList()),
        )
    }

    @Test
    fun aServersVideoIsWhatTheServerSays() {
        val episode = ServerItem("e", ItemType.Episode, "The Keeper", seriesName = "The Quiet Harbour", episodeIndex = 9, seasonIndex = 1, runtime = 1440.0)
        assertEquals(VideoQuery("The Quiet Harbour", season = 1, episode = 9, duration = 1440.0), VideoQuery.server(episode))
        val film = ServerItem("f", ItemType.Film, "Lantern Night", runtime = 5400.0)
        assertEquals(VideoQuery("Lantern Night", movie = true, duration = 5400.0), VideoQuery.server(film))
    }
}
