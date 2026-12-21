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
import app.mizune.servers.Numbered
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerCopy
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerListings
import app.mizune.servers.ServerPlace
import app.mizune.servers.ServerStatus
import app.mizune.servers.ShowName
import app.mizune.servers.canPlace
import app.mizune.servers.folderShowName
import app.mizune.servers.matchShows
import app.mizune.servers.seasonNumber
import app.mizune.servers.serverOnly
import app.mizune.servers.serverShowName
import app.mizune.ui.LoadServerHomes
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
                folder = to?.localShow?.let(::File)
                place = to
            }
            DesktopTheme(null) {
                LoadServerHomes(app.servers, app.serverLibrary)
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
            // the files take the server's titles for their episodes
            assertEquals(0, count("Episode 6"))
            assertEquals(1, count("The Coast Road"))
            assertEquals(1, count("No Stamp"))
        }
    }

    @Test
    fun serverShowsSayHowManyEpisodesTheyHaveAndHowManyAreWatched() {
        fixture.signIn()
        library {
            waitFor("Another Show")
            // a server's show, and the folder merged with one: its six files and the server's three others
            waitFor("6 videos")
            waitFor("9 videos · 3 watched")
            waitFor("7 videos · 2 watched")
        }
    }

    @Test
    fun theLocalFoldersAreNamedWhenAServerHasAGroupOfItsOwn() {
        fixture.signIn(mixed = false)
        library {
            waitFor("ON HOME SERVER")
            waitFor(
                when {
                    isMac -> "ON THIS MAC"
                    isWindows -> "ON THIS PC"
                    else -> "ON THIS COMPUTER"
                },
            )
        }
    }

    @Test
    fun theLocalFoldersAreNotNamedWhenTheServerIsMixedIn() {
        fixture.signIn()
        library {
            waitFor("Another Show")
            assertEquals(0, count("ON THIS MAC") + count("ON THIS PC") + count("ON THIS COMPUTER"))
        }
    }

    @Test
    fun inTheirOwnGroupEachCopyKeepsItsCard() {
        fixture.signIn(mixed = false)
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
            // still one card with the folder's, under Continue watching and in the library
            waitFor("Show Name", 2)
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
        val home = kept.home!!
        assertEquals(was.items, home.items)
        assertEquals(was.resume, home.resume)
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

    /** Folder names, the server's shows and which of them each folder is merged with. */
    private class Matching(val folders: List<String>, val shows: List<ServerItem>, vararg val merged: Pair<String, String>)

    private fun show(name: String, year: Int? = null, vararg ids: Pair<String, String>, id: String = name) =
        ServerItem(id, ItemType.Show, name, year = year, providerIds = ids.toMap())

    private fun merged(folders: List<String>, vararg servers: List<ServerItem>): Map<String, List<String>> = matchShows(
        folders.associateWith(::folderShowName),
        servers.map { shows -> shows.associate { it.id to serverShowName(it) } },
    )

    @Test
    fun showsAreMatchedByTitleYearAndIds() {
        val cases = listOf(
            // titles: case, width, release tags and a year
            Matching(listOf("[Group] Show Name (1080p)"), listOf(show("show name")), "[Group] Show Name (1080p)" to "show name"),
            Matching(listOf("ＳＨＯＷ　ＮＡＭＥ"), listOf(show("Show Name")), "ＳＨＯＷ　ＮＡＭＥ" to "Show Name"),
            Matching(listOf("Show_Name_(2019)_[BD]"), listOf(show("Show Name", 2019)), "Show_Name_(2019)_[BD]" to "Show Name"),
            Matching(listOf("Show Name"), listOf(show("Show Name (2019)", id = "a")), "Show Name" to "a"),
            Matching(listOf("Show Name"), listOf(show("Show Name 2"))),
            Matching(listOf("Show Name S2"), listOf(show("Show Name"))),
            Matching(listOf("Show Name 2019"), listOf(show("Show Name", 2019))),
            // years must agree where both have one
            Matching(listOf("Show Name (2019)"), listOf(show("Show Name", 2021))),
            Matching(listOf("Show Name (2019)"), listOf(show("Show Name")), "Show Name (2019)" to "Show Name"),
            Matching(listOf("Show Name (2019)"), listOf(show("Show Name (2021)", id = "a"))),
            // ids, in Jellyfin's style and Plex's
            Matching(listOf("Show Name [tvdbid-12]"), listOf(show("Show Name", null, "tvdb" to "12")), "Show Name [tvdbid-12]" to "Show Name"),
            Matching(listOf("Show Name {tvdb-12}"), listOf(show("Show Name", null, "tvdb" to "13"))),
            Matching(listOf("Show Name [tmdbid-7]"), listOf(show("Show Name", null, "tmdb" to "8"))),
            Matching(listOf("Show Name {imdb-tt004}"), listOf(show("Show Name", null, "imdb" to "tt005"))),
            Matching(listOf("Show Name {tvdb-12}"), listOf(show("Show Name", null, "tmdb" to "8")), "Show Name {tvdb-12}" to "Show Name"),
            Matching(listOf("Another Show {tvdb-12}"), listOf(show("Show Name", null, "tvdb" to "12"))),
            // a year or an id tells two of a title apart
            Matching(
                listOf("Show Name (2019)"),
                listOf(show("Show Name", 2019, id = "old"), show("Show Name", 2021, id = "new")),
                "Show Name (2019)" to "old",
            ),
            Matching(
                listOf("Show Name (2019)", "Show Name (2021)"),
                listOf(show("Show Name", 2019, id = "old"), show("Show Name", 2021, id = "new")),
                "Show Name (2019)" to "old",
                "Show Name (2021)" to "new",
            ),
            // two server shows could be the folder
            Matching(listOf("Show Name"), listOf(show("Show Name", 2019, id = "old"), show("Show Name", 2021, id = "new"))),
            // two folders could be the server's show
            Matching(listOf("Show Name", "[Group] Show Name"), listOf(show("Show Name"))),
            Matching(listOf("Show Name", "Show Name (2019)"), listOf(show("Show Name", 2019))),
        )
        for (case in cases) {
            assertEquals(
                "${case.folders} among ${case.shows}",
                case.merged.associate { it.first to listOf(it.second) },
                merged(case.folders, case.shows),
            )
        }
    }

    @Test
    fun serversMustAgreeWithEachOther() {
        val folder = listOf("Show Name")
        val old = show("Show Name", 2019, id = "a")
        assertEquals(mapOf("Show Name" to listOf("a", "b")), merged(folder, listOf(old), listOf(show("Show Name", id = "b"))))
        assertTrue(merged(folder, listOf(old), listOf(show("Show Name", 2021, id = "b"))).isEmpty())
        // doubt about one server's is doubt about the folder
        assertTrue(merged(folder, listOf(old), listOf(show("Show Name", id = "b"), show("Show Name", id = "c"))).isEmpty())
    }

    @Test
    fun episodesArePlacedOnlyWhereTheirNumbersCanBe() {
        fun files(season: Int?, numbers: IntRange) = numbers.map { Numbered(season, it) }
        fun unnumbered(count: Int) = List(count) { Numbered(null, null) }
        val one = files(1, 1..12)
        val two = files(1, 1..12) + files(2, 1..12)
        val cases = listOf(
            Triple(files(null, 1..6), one, true),
            Triple(emptyList<Numbered>(), two, true),
            // one season: absolute numbers have nowhere else to be
            Triple(files(null, 1..24), one, true),
            Triple(files(null, 1..12), two, true),
            Triple(files(null, 1..13), two, false),
            Triple(files(null, 13..24), two, false),
            Triple(files(2, 1..12), two, true),
            Triple(files(2, 13..24), two, false),
            // a season the server lacks is listed by itself
            Triple(files(3, 1..12), two, true),
            // specials aren't counted
            Triple(files(0, 1..30), two, true),
            Triple(files(null, 1..24), one + Numbered(0, 1), true),
            // no first season to take a number to be in
            Triple(files(null, 1..6), files(2, 1..12), false),
            Triple(files(2, 1..6), files(2, 1..12), true),
            // without seasons
            Triple(files(null, 1..6), files(null, 1..12), true),
            // files without numbers
            Triple(files(null, 1..2) + unnumbered(2), one, true),
            Triple(files(null, 1..2) + unnumbered(3), one, false),
            Triple(unnumbered(1), one, false),
        )
        for ((local, server, placed) in cases) assertEquals("$local in $server", placed, canPlace(local, server))
    }

    @Test
    fun aFoldersVideosAreNumberedBySeason() {
        fun video(path: String) = File(fixture.root, path).apply { parentFile.mkdirs() }.writeText(path)
        video("Station in the Rain/Season 2/Station in the Rain - 01.mkv")
        video("Station in the Rain/Extras/Interview.mkv")
        video("Station in the Rain/Station in the Rain S01E03.mkv")
        video("Harbour/Part 1/Harbour - 01.mkv")
        val shows = localShows(fixture.root).associate { it.dir.name to it.episodes }
        assertEquals(listOf(Numbered(1, 3), Numbered(2, 1)), shows["Station in the Rain"])
        assertEquals(listOf(Numbered(null, null)), shows["Harbour"])
    }

    @Test
    fun aShowOfAnotherYearKeepsItsOwnCard() {
        File(fixture.root, "Show Name").renameTo(File(fixture.root, "Show Name (2019)"))
        fixture.server.redate("Show Name", 2021)
        fixture.signIn()
        library {
            waitFor("Another Show")
            // the server's under Continue watching and in the library, and the folder's own name
            waitFor("Show Name", 2)
            waitFor("Show Name (2019)")
        }
    }

    @Test
    fun absoluteNumbersAcrossSeasonsAreLeftApart() {
        fun video(number: Int) = File(fixture.root, "Station in the Rain/Station in the Rain - 0$number.mkv")
        (1..7).forEach { video(it).apply { parentFile.mkdirs() }.writeText("$it") }
        fixture.signIn()
        library {
            // the folder and the server's show, and the server's under Continue watching
            waitFor("Station in the Rain", 3)
            waitUntil(timeoutMillis = 10_000) {
                val show = ServerCopy(fixture.account, fixture.server.item("Station in the Rain"))
                app.serverLibrary.numbering(show) != null
            }
            waitFor("Station in the Rain", 3)
        }
        assertNull(showMatches(app, localShows(fixture.root))[video(1).parentFile])
    }

    @Test
    fun titlesAndSeasonFoldersAreRecognised() {
        assertEquals(folderShowName("Show Name 2"), folderShowName("ＳＨＯＷ　ｎａｍｅ　２"))
        assertEquals(ShowName("show name", 2019, mapOf("tvdb" to "12")), folderShowName("Show Name (2019) [tvdbid-12]"))
        assertEquals(ShowName("show name", 2019), folderShowName("Show Name （2019） (1080p)"))
        assertEquals(2, seasonNumber("Season 2"))
        assertEquals(1, seasonNumber("S01"))
        assertEquals(3, seasonNumber("第3期"))
        assertEquals(0, seasonNumber("Specials"))
        assertNull(seasonNumber("Extras"))
        assertNull(seasonNumber("Show Name"))
    }
}
