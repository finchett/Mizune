package app.mizune.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.servers.DiscoveredServer
import app.mizune.servers.MemoryServerSecrets
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerStatus
import app.mizune.ui.AppTheme
import app.mizune.ui.CheckServers
import app.mizune.ui.MediaServers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.prefs.Preferences
import javax.imageio.ImageIO

/**
 * Settings' Media servers card and the sign-in dialog, against stand-ins for Jellyfin and
 * plex.tv. MIZUNE_TEST_SHOTS keeps a picture of each step.
 */
@OptIn(ExperimentalTestApi::class)
class ServerSignInTest {
    private val node = "app/mizune-test-sign-in"
    private val shots = System.getenv("MIZUNE_TEST_SHOTS")?.let(::File)?.apply { mkdirs() }
    private val settings = run {
        Preferences.userRoot().node(node).removeNode()
        Settings(node)
    }
    private val secrets = MemoryServerSecrets()
    private val jellyfin = FakeJellyfin()
    private val plex = FakePlexTv()
    private val opened = CopyOnWriteArrayList<String>()
    private val servers = MediaServers(
        settings, secrets, APP_VERSION, { "Test computer" },
        plexTv = plex.url,
        discover = { listOf(DiscoveredServer("server-1", "Home server", jellyfin.url)) },
        openPage = { opened += it },
    )

    @After
    fun tidy() {
        jellyfin.stop()
        plex.stop()
        Preferences.userRoot().node(node).removeNode()
    }

    /** Pictures are taken at twice the size, to look over. */
    private val scale = if (shots != null) 2f else 1f

    private fun test(block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = (900 * scale).toInt(), height = (640 * scale).toInt()) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(scale)) {
                    DesktopTheme(AppTheme.Jade) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp)) {
                            MediaServersSection(servers)
                        }
                        ServerSignInDialog(servers)
                    }
                }
            }
            block()
        }

    private fun ComposeUiTest.has(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.await(text: String) = waitUntil(text, timeoutMillis = 10_000) { has(text) }
    private fun ComposeUiTest.click(text: String) = onNodeWithText(text).performClick()
    private fun ComposeUiTest.type(field: Int, text: String) = onAllNodes(hasSetTextAction())[field].performTextReplacement(text)
    private fun ComposeUiTest.closed() = waitUntil(timeoutMillis = 10_000) { servers.signIn == null }
    private fun ComposeUiTest.shoot(name: String) {
        waitForIdle()
        shots?.let { ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(it, "servers-$name.png")) }
    }

    @Test
    fun jellyfinByPasswordThenSignOutSignInAndRemove() = test {
        click("+ Add a server…")
        await("Choose a Jellyfin server on this network")
        shoot("jellyfin-start")
        click("Continue")
        await("Sign in to Home server")
        await("Use Quick Connect")
        type(0, "aki")
        type(1, "wrong")
        click("Sign in")
        await("The user name or password isn't right.")
        shoot("jellyfin-password")
        type(1, "right")
        click("Sign in")
        closed()
        val account = servers.accounts.single()
        assertEquals("jellyfin-token", secrets.read(account.id))
        assertEquals(ServerStatus.Ok, servers.status(account))
        await("Jellyfin · signed in as aki")

        click("Sign out")
        await("Signed out")
        shoot("signed-out")
        assertNull(secrets.read(account.id))
        click("Sign in…")
        await("Sign in to Home server")
        type(1, "right")
        click("Sign in")
        closed()
        assertEquals(account.id, servers.accounts.single().id)
        await("signed in as aki")
        shoot("card")

        click("Remove…")
        await("Remove Home server?")
        shoot("remove")
        click("Cancel")
        assertEquals(1, servers.accounts.size)
        click("Remove…")
        click("Remove")
        waitUntil(timeoutMillis = 10_000) { servers.accounts.isEmpty() }
        assertNull(secrets.read(account.id))
        await("No media servers")
        shoot("card-empty")
    }

    @Test
    fun jellyfinAddressThatIsNotOneThenQuickConnect() = test {
        click("+ Add a server…")
        await("Choose a Jellyfin server on this network")
        type(0, plex.url)
        click("Continue")
        await("isn't a Jellyfin server")
        type(0, "http://127.0.0.1:1")
        click("Continue")
        await("Mizune couldn't reach a Jellyfin server at that address.")
        type(0, jellyfin.url)
        click("Continue")
        await("Use Quick Connect")
        click("Use Quick Connect")
        await("482917")
        await("Waiting for Jellyfin")
        shoot("quick-connect")
        jellyfin.codeEntered = true
        closed()
        assertEquals("jellyfin-token", secrets.read(servers.accounts.single().id))
    }

    @Test
    fun cancellingQuickConnectStopsAsking() = test {
        click("+ Add a server…")
        await("Choose a Jellyfin server on this network")
        click("Continue")
        await("Use Quick Connect")
        click("Use Quick Connect")
        await("482917")
        waitUntil(timeoutMillis = 10_000) { "GET /QuickConnect/Connect" in jellyfin.requests }
        click("Cancel")
        closed()
        val asked = jellyfin.requests.size
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        assertEquals(asked, jellyfin.requests.size)
        assertEquals(emptyList<ServerAccount>(), servers.accounts)
    }

    @Test
    fun plexThroughTheBrowser() = test {
        click("+ Add a server…")
        click("Plex")
        await("Your password goes to Plex, not to Mizune.")
        shoot("plex-start")
        click("Sign in with Plex")
        await("Continue in your browser")
        waitUntil(timeoutMillis = 10_000) { opened.size == 1 }
        click("Open the page again")
        waitUntil(timeoutMillis = 10_000) { opened.size == 2 }
        assertEquals(opened[0], opened[1])
        shoot("plex-waiting")
        plex.approved = true
        await("Choose a Plex server")
        await("On this network")
        await("Shared with you")
        await("Remote Watch Pass")
        shoot("plex-choose")
        click("Spare room")
        click("Add")
        closed()
        val account = servers.accounts.single()
        assertEquals(ServerKind.Plex, account.kind)
        assertEquals("Spare room", account.name)
        assertEquals("aki", account.userName)
        assertEquals("token-for-machine-2", secrets.read(account.id))

        // signing in again goes straight back to the same server
        servers.signOut(account)
        await("Signed out")
        click("Sign in…")
        await("Sign in to Spare room")
        click("Sign in with Plex")
        closed()
        assertEquals(account.id, servers.accounts.single().id)
        assertEquals("token-for-machine-2", secrets.read(account.id))
    }

    /** The card with a server of each kind, one fine and one not, for the pictures. */
    @Test
    fun cardWithEachKind() {
        val home = ServerAccount("one", ServerKind.Jellyfin, "Home server", "server-1", listOf("http://192.0.2.1:8096"), "user-1", "aki")
        val living = ServerAccount("two", ServerKind.Plex, "Living room", "machine-1", listOf("http://192.0.2.2:32400"), "7", "aki")
        val answers = mapOf(home.id to FakeMediaServer(home), living.id to FakeMediaServer(living))
        val both = MediaServers(settings, secrets, APP_VERSION, { "Test computer" }, openPage = {}, discover = { emptyList() }) { of, _, _ ->
            answers.getValue(of.id)
        }
        both.add(home, "t")
        both.add(living, "t")
        runDesktopComposeUiTest(width = (900 * scale).toInt(), height = (640 * scale).toInt()) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(scale)) {
                    DesktopTheme(AppTheme.Jade) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp)) {
                            MediaServersSection(both)
                        }
                    }
                }
            }
            both.check()
            await("Living room")
            shoot("card-both")
            answers.getValue(living.id).status = ServerStatus.Unreachable
            both.check()
            waitForIdle()
            shoot("card-unreachable")
            answers.getValue(living.id).status = ServerStatus.SignedOut
            both.check()
            waitForIdle()
            shoot("card-signed-out")
        }
    }

    @Test
    fun checksWhenShownAndWhenTheWindowRegainsFocus() =runDesktopComposeUiTest {
        servers.add(ServerAccount("one", ServerKind.Jellyfin, "Home server", "server-1", listOf(jellyfin.url), "user-1", "aki"), "t")
        var focused by androidx.compose.runtime.mutableStateOf(false)
        fun checks() = jellyfin.requests.count { it == "GET /Users/Me" }
        setContent { CheckServers(servers, focused) }
        waitUntil(timeoutMillis = 10_000) { checks() == 1 }
        focused = true
        waitUntil(timeoutMillis = 10_000) { checks() == 2 }
        mainClock.advanceTimeBy(120_000)
        focused = false
        waitForIdle()
        assertEquals(2, checks())
    }
}
