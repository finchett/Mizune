package app.mizune.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.servers.ItemType
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The library with a media server's shows in it, against an in-memory server. */
@OptIn(ExperimentalTestApi::class)
class ServerLibraryTest {
    private val fixture = ServerFixture("app/mizune-test-server-library")
    private val app = fixture.app
    private val opened = mutableListOf<Video>()

    @After
    fun tidy() = fixture.close()

    private fun library(app: DesktopApp = this.app, test: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(width = 1100, height = 1400) {
        setContent {
            var folder by remember { mutableStateOf<File?>(null) }
            var place by remember { mutableStateOf<ServerPlace?>(null) }
            val openFolder = { to: File ->
                folder = to
                place = null
            }
            val openPlace = { to: ServerPlace? ->
                folder = to?.localShow
                place = to
            }
            DesktopTheme(null) {
                LoadServerHomes(app)
                Chrome(
                    header = { LibraryHeader(app, folder, openFolder, onOpenSettings = {}, place = place, onOpenPlace = openPlace) },
                    body = { LibraryBody(app, folder, openFolder, { opened += it }, place, openPlace) },
                )
            }
        }
        test()
    }

    private fun ComposeUiTest.count(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun ComposeUiTest.waitFor(text: String, times: Int = 1) =
        waitUntil("$times of $text", 10_000) { count(text) == times }

    private fun ComposeUiTest.open(text: String) = onAllNodesWithText(text).onFirst().performClick()

    @Test
    fun aShowInBothPlacesIsOneCardAndOneListOfEpisodes() {
        fixture.signIn()
        library {
            waitFor("Another Show")
            // once under Continue watching (the server's) and once in the library
            waitFor("Show Name", 2)
            waitFor("Lighthouse on Wednesday")
            onAllNodesWithText("Show Name").get(1).performClick()
            // six files here, and the server's seventh to ninth
            waitFor("Last Delivery")
            assertEquals(1, count("Return to Sender"))
            assertEquals(1, count("Episode 6"))
            assertEquals(0, count("No Stamp"))
        }
    }

    @Test
    fun inTheirOwnGroupEachCopyKeepsItsCard() {
        fixture.signIn()
        fixture.settings.setServerShowsMixed("one", false)
        library {
            waitFor("ON HOME SERVER")
            // the local folder, the server's show, and the server's under Continue watching
            waitFor("Show Name", 3)
            onAllNodesWithText("Show Name").get(2).performClick()
            waitFor("No Stamp")
            waitFor("On Home server")
            assertEquals(0, count("Episode 6"))
        }
    }

    @Test
    fun aShowOfSeveralSeasonsListsThemAndAServerVideoOpens() {
        fixture.signIn()
        library {
            waitFor("Station in the Rain", 2)
            onAllNodesWithText("Station in the Rain").get(1).performClick()
            waitFor("Season 2")
            open("Season 2")
            waitFor("The First Train", 0)
            waitFor("Fair Weather")
            open("Fair Weather")
            waitUntil("the video to open", 10_000) { opened.isNotEmpty() }
            assertEquals("Station in the Rain/2/1", (opened.single() as ServerVideo).item.id)
        }
    }

    @Test
    fun markingAServerEpisodeWatchedTellsTheServer() {
        fixture.signIn()
        library {
            waitFor("Another Show")
            open("Another Show")
            waitFor("No Stamp")
            onNodeWithText("No Stamp").performMouseInput { click(button = MouseButton.Secondary) }
            open("Mark as watched")
            waitUntil(timeoutMillis = 10_000) { fixture.server.played == listOf("Another Show/1/4" to true) }
        }
    }

    @Test
    fun anUnreachableServersCardsStayButDoNotOpen() {
        fixture.signIn()
        fixture.answer(ServerStatus.Unreachable)
        library {
            waitFor("Another Show")
            onNodeWithText("Another Show").performMouseInput { click() }
            waitForIdle()
            // under Continue watching and in the library, both local, and nothing opened
            assertEquals(2, count("Paper Planes"))
            assertEquals(0, count("No Stamp"))
        }
    }

    private val keptFile get() = File(fixture.dir, "cache/servers/${fixture.account.id}.json")

    @Test
    fun anUnreachableServersCardsAreThereAfterARestart() {
        fixture.signIn()
        library {
            waitFor("Another Show")
            open("Another Show")
            waitFor("No Stamp")
        }
        fixture.server.status = ServerStatus.Unreachable
        val later = fixture.launch()
        later.servers.check()
        library(later) {
            waitFor("Another Show")
            waitFor("Lighthouse on Wednesday")
            onNodeWithText("Another Show").performMouseInput { click() }
            waitForIdle()
            assertEquals(2, count("Paper Planes"))
            assertEquals(0, count("No Stamp"))
        }
        // and what was opened is still listed, without asking
        val show = ServerCopy(fixture.account, fixture.server.item("Another Show"))
        val season = later.serverLibrary.children(show)!!.single()
        assertEquals(6, later.serverLibrary.children(ServerCopy(fixture.account, season))!!.size)
    }

    @Test
    fun whatIsKeptIsTheItemsAndNothingOfTheSignIn() {
        fixture.signIn()
        val was = app.serverLibrary.home(fixture.account)!!
        val kept = ServerListings(File(fixture.dir, "cache/servers")).read(fixture.account)!!
        assertEquals(was.items, kept.home!!.items)
        assertEquals(was.resume, kept.home!!.resume)
        val text = keptFile.readText()
        assertFalse("token" in text)
        assertFalse(fixture.account.addresses.single() in text)
        // another user's aren't this one's
        assertNull(ServerListings(File(fixture.dir, "cache/servers")).read(fixture.account.copy(userId = "user-2")))
    }

    @Test
    fun signingOutOrRemovingDeletesWhatWasKept() {
        for (leave in listOf<(ServerAccount) -> Unit>(app.servers::signOut, app.servers::remove)) {
            fixture.signIn()
            assertTrue(keptFile.isFile)
            leave(fixture.account)
            assertFalse(keptFile.exists())
            assertNull(app.serverLibrary.home(fixture.account))
            assertNull(fixture.launch().serverLibrary.home(fixture.account))
        }
    }

    @Test
    fun aSignedOutServersShowsLeaveTheLibrary() {
        fixture.signIn()
        library {
            waitFor("Another Show")
            fixture.answer(ServerStatus.SignedOut)
            waitFor("Another Show", 0)
            waitFor("Show Name")
            onNode(hasContentDescription("Home server, Jellyfin server")).performClick()
            waitFor("The server signed Mizune out.")
            waitFor("Sign in…")
        }
    }

    @Test
    fun theMenuSaysMizuneIsNotSignedInAfterSigningOut() {
        fixture.signIn()
        library {
            waitFor("Another Show")
            app.servers.signOut(fixture.account)
            waitFor("Another Show", 0)
            onNode(hasContentDescription("Home server, Jellyfin server")).performClick()
            waitFor("Mizune isn't signed in to this server.")
            assertEquals(0, count("The server signed Mizune out."))
        }
    }

    @Test
    fun artworkIsFetchedOnceAndKept() {
        fixture.signIn()
        val show = ServerVideo(fixture.account, fixture.server.item("Another Show"))
        fun wait(thumbnails: Thumbnails) {
            thumbnails.request(show, "20%")
            val until = System.currentTimeMillis() + 10_000
            while (thumbnails.cached(show) == null && System.currentTimeMillis() < until) Thread.sleep(20)
        }
        wait(app.thumbnails)
        // as a later launch would, with only what's on disk
        wait(Thumbnails(File(fixture.dir, "cache")) { null })
        assertEquals(listOf("Another Show"), fixture.server.images.toList())
    }

    @Test
    fun onlyEpisodesThatAreNotFilesAreListedFromAServer() {
        fun episode(season: Int, number: Int?, id: String = "$season/$number") =
            ServerCopy(fixture.account, ServerItem(id, ItemType.Episode, id, seasonIndex = season, episodeIndex = number))
        val first = listOf(episode(1, 1), episode(1, 2), episode(1, 3), episode(2, 1), episode(1, null, "extra"))
        val second = listOf(episode(1, 3, "again"), episode(1, 4))
        assertEquals(
            listOf("1/3", "2/1", "extra", "1/4"),
            serverOnly(listOf(first, second), listOf(1 to 1, null to 2)).map { it.item.id }.filter { it != "1/2" },
        )
        assertEquals(listOf("2/1"), serverOnly(listOf(listOf(episode(2, 1))), listOf(1 to 1)).map { it.item.id })
    }

    @Test
    fun titlesAndSeasonFoldersAreRecognised() {
        assertEquals(titleKey("Show Name 2"), titleKey("ＳＨＯＷ　ｎａｍｅ　２"))
        assertEquals(2, seasonNumber("Season 2"))
        assertEquals(1, seasonNumber("S01"))
        assertEquals(3, seasonNumber("第3期"))
        assertEquals(0, seasonNumber("Specials"))
        assertNull(seasonNumber("Extras"))
        assertNull(seasonNumber("Show Name"))
    }
}
