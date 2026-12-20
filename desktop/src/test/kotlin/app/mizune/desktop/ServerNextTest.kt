package app.mizune.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.servers.ItemType
import app.mizune.servers.ServerItem
import app.mizune.ui.LoadServerHomes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** A media server's shows mixed with local files: what comes next, and what there is to go on with. */
@OptIn(ExperimentalTestApi::class)
class ServerNextTest {
    private val fixture = ServerFixture("app/mizune-test-server-next")
    private val app = fixture.app

    @After
    fun tidy() = fixture.close()

    private fun local(path: String) = LocalVideo(File(fixture.root, path))

    private fun showName(episode: Int) = local("Show Name/[Group] Show Name - 0$episode (1080p).mkv")

    private fun server(show: String, season: Int, episode: Int) = ServerVideo(
        fixture.account,
        fixture.server.children(ServerItem("$show/$season", ItemType.Season, ""))[episode - 1],
    )

    private fun after(video: Video) = when (val next = nextVideo(app, video)) {
        null -> null
        is LocalVideo -> next.file.name
        is ServerVideo -> next.item.id
    }

    @Test
    fun aMergedShowGoesOnFromOnePlaceToTheOther() {
        fixture.signIn()
        showName(3).file.delete()
        assertEquals("Show Name/1/3", after(showName(2)))
        assertEquals(showName(4).file.name, after(server("Show Name", 1, 3)))
        assertEquals("Show Name/1/7", after(showName(6)))
        // the server's copy of an episode that's listed as the file here
        assertEquals("Show Name/1/7", after(server("Show Name", 1, 6)))
        assertEquals("Show Name/1/8", after(server("Show Name", 1, 7)))
        assertEquals(null, after(server("Show Name", 1, 9)))
    }

    @Test
    fun aSeasonFolderLeadsIntoTheServersNextSeason() {
        fun video(number: Int) = local("Station in the Rain/Season 1/Station in the Rain - 0$number.mkv")
        (1..4).forEach { video(it).file.apply { parentFile.mkdirs() }.writeText("$it") }
        fixture.signIn()
        assertEquals(video(4).file.name, after(video(3)))
        assertEquals("Station in the Rain/2/1", after(video(4)))
        assertEquals("Station in the Rain/2/2", after(server("Station in the Rain", 2, 1)))
    }

    @Test
    fun aShowNoServerHasGoesOnThroughItsFolder() {
        fixture.signIn()
        assertEquals("Paper Planes - 02.mkv", after(local("Paper Planes/Paper Planes - 01.mkv")))
        assertEquals(null, after(local("Paper Planes/Paper Planes - 03.mkv")))
    }

    private fun library(test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(width = 1100, height = 1400) {
        setContent {
            val folder = remember { mutableStateOf<File?>(null) }
            DesktopTheme(null) {
                LoadServerHomes(app.servers, app.serverLibrary)
                LibraryBody(app, folder.value, { folder.value = it }, {}, null, {})
            }
        }
        test()
    }

    private fun ComposeUiTest.waitFor(text: String, times: Int) = waitUntil("$times of $text", 10_000) {
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size == times
    }

    @Test
    fun aServersVideoStoppedHereIsGoneOnWithUntilTakenOut() {
        fixture.signIn()
        // not in the server's own list
        val film = app.serverLibrary.home(fixture.account)!!.items.first { it.type == ItemType.Film }
        val video = ServerVideo(fixture.account, film)
        app.settings.savePosition(video.key, 600.0, 5400.0)
        library {
            // under Continue watching with its time left, and in the library
            waitFor("80 min left", 0)
            waitFor("1 h 20 min left", 1)
            waitFor("Lighthouse on Wednesday", 2)
            runOnIdle { app.settings.hideFromRow(video.key) }
            waitFor("Lighthouse on Wednesday", 1)
            runOnIdle { app.settings.savePosition(video.key, 700.0, 5400.0) }
            waitFor("Lighthouse on Wednesday", 2)
        }
    }
}
