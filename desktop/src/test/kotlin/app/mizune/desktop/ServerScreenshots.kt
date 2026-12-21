package app.mizune.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerPlace
import app.mizune.servers.ServerStatus
import app.mizune.ui.AppTheme
import app.mizune.ui.LoadServerHomes
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * The library with a media server, rendered offscreen at twice the size, to look over: made-up
 * shows from an in-memory server. Writes to MIZUNE_TEST_SERVER_SHOTS and skips itself without it.
 * The traffic lights are stand-ins where macOS draws its own.
 */
@OptIn(ExperimentalTestApi::class)
class ServerScreenshots {
    private val out = System.getenv("MIZUNE_TEST_SERVER_SHOTS")?.takeIf { it.isNotBlank() }?.let(::File)
    private val scale = 2f

    @Test
    fun takeThem() {
        assumeTrue("set MIZUNE_TEST_SERVER_SHOTS", out != null)
        out!!.mkdirs()
        mac("mac-home-mixed")
        mac("mac-home-large-picture", setUp = { it.settings.updateLargePictures(true) })
        mac("mac-menu", menu = true)
        mac("mac-own-group", setUp = { it.settings.setServerShowsMixed(it.account.id, false) })
        mac("mac-inside-server-show", open = "Another Show")
        mac("mac-same-show-merged", open = "Show Name", nth = 1)
        mac("mac-seasons", open = "Station in the Rain", nth = 1)
        mac("mac-unreachable", answer = ServerStatus.Unreachable)
        mac("mac-unreachable-menu", answer = ServerStatus.Unreachable, menu = true)
        mac("mac-signed-out", answer = ServerStatus.SignedOut)
        mac("mac-signed-out-menu", answer = ServerStatus.SignedOut, menu = true)
        mac("mac-jellyfin-and-plex", setUp = {
            it.app.servers.add(ServerAccount("two", ServerKind.Plex, "Attic", "machine-1", listOf("http://192.0.2.2:32400"), "7", "aki"), "token")
        })
        shot("linux-home", drawsFrame = true)
        shot("linux-inside-server-show", drawsFrame = true, open = "Another Show")
        shot("linux-menu", drawsFrame = true, menu = true)
    }

    private fun mac(
        name: String,
        setUp: (ServerFixture) -> Unit = {},
        answer: ServerStatus? = null,
        open: String? = null,
        nth: Int = 0,
        menu: Boolean = false,
    ) = shot(name, drawsFrame = false, setUp, answer, open, nth, menu)

    private fun shot(
        name: String,
        drawsFrame: Boolean,
        setUp: (ServerFixture) -> Unit = {},
        answer: ServerStatus? = null,
        open: String? = null,
        nth: Int = 0,
        menu: Boolean = false,
    ) = ServerFixture("app/mizune-test-server-shots").use { fixture ->
        val app = fixture.app
        fixture.signIn()
        setUp(fixture)
        runDesktopComposeUiTest(width = (920 * scale).toInt(), height = (760 * scale).toInt()) {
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
                CompositionLocalProvider(LocalDensity provides Density(scale), LocalTrafficLights provides !drawsFrame) {
                    DesktopTheme(AppTheme.Jade) {
                        LoadServerHomes(app.servers, app.serverLibrary)
                        Box(Modifier.fillMaxSize()) {
                            Chrome(
                                hairline = false,
                                overlaid = app.settings.largePictures,
                                clear = app.pictureUnderHeader != null,
                                header = {
                                    // the room the window's buttons take, which Chrome leaves only off a Mac
                                    Box(Modifier.padding(end = if (drawsFrame) 100.dp else 0.dp)) {
                                        LibraryHeader(
                                            app, folder, openFolder, onOpenSettings = {}, drawsFrame = drawsFrame,
                                            place = place, onOpenPlace = openPlace,
                                        )
                                    }
                                },
                                body = { LibraryBody(app, folder, openFolder, {}, place, openPlace) },
                            )
                            if (drawsFrame) {
                                val window = remember { WindowFrame(java.awt.Frame(), WindowState()) }
                                Box(Modifier.align(Alignment.TopEnd)) { WindowButtons(window, onClose = {}, onDark = false) }
                            } else {
                                TrafficLightStandIns()
                            }
                        }
                    }
                }
            }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Paper Planes").fetchSemanticsNodes().isNotEmpty() }
            settle()
            // after the pictures have arrived, as they would have while the server still answered
            if (answer != null) {
                fixture.answer(answer)
                settle()
            }
            if (open != null) {
                onAllNodesWithText(open)[nth].performClick()
                settle()
            }
            if (menu) {
                onNode(hasContentDescription("Home server, Jellyfin server")).performClick()
                settle()
            }
            ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
        }
    }

    /** Listings and pictures arrive from background threads. */
    private fun ComposeUiTest.settle() = repeat(8) {
        Thread.sleep(150)
        waitForIdle()
    }

    /** Where MacTrafficLights puts them: the first as far in as half the header's height. */
    @androidx.compose.runtime.Composable
    private fun TrafficLightStandIns() {
        Canvas(Modifier.fillMaxSize()) {
            listOf(0xFFFF5F57, 0xFFFEBC2E, 0xFF28C840).forEachIndexed { i, colour ->
                val x = HeaderHeight / 2 + (MacTrafficLights.LIGHT_SPACING * i).dp
                drawCircle(Color(colour), (MacTrafficLights.LIGHT_RADIUS - 1).dp.toPx(), Offset(x.toPx(), (HeaderHeight / 2).toPx()))
            }
        }
    }
}
