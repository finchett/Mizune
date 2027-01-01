package app.mizune

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import app.mizune.ui.InterfaceLanguage
import android.view.MotionEvent
import app.mizune.library.LibraryFile
import app.mizune.triggers.ShoulderTriggers
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.isSystemInDarkTheme
import app.mizune.ui.Motion
import app.mizune.ui.PhoneTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.mizune.ui.AnkiStatus
import app.mizune.ui.CheckServers
import app.mizune.ui.LibraryScreen
import app.mizune.ui.Onboarding
import app.mizune.ui.PlayerScreen
import app.mizune.ui.ServerSignInDialog
import app.mizune.ui.SettingsScreen
import app.mizune.update.AppUpdateState
import kotlinx.coroutines.android.awaitFrame
import java.io.File

sealed interface Screen {
    data object Welcome : Screen
    data object Library : Screen
    /** [servers]: opened at the media servers, from a server icon's menu. */
    data class Settings(val servers: Boolean = false) : Screen
    data class Player(val video: PlayerVideo) : Screen
}

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf<Screen>(Screen.Library)

    /** Next screen to show after one frame on the library (lets the old player release mpv first). */
    private var pendingScreen by mutableStateOf<Screen?>(null)

    // A change of language should keep the current screen, including an open video.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val prefs = (application as App).prefs
        prefs.refreshLanguages()
        InterfaceLanguage.current = prefs.displayLanguage
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        app.prefs.refreshLanguages()
        InterfaceLanguage.current = app.prefs.displayLanguage
        enableEdgeToEdge()
        hideSystemBars()
        // the welcome again, for trying it: adb shell am start -n app.mizune/.MainActivity --ez welcome true
        if (!app.prefs.onboarded || intent?.getBooleanExtra("welcome", false) == true) screen = Screen.Welcome
        if (savedInstanceState == null) handleViewIntent(intent)
        setContent {
            val theme = app.appearance.theme(isSystemInDarkTheme())
            PhoneTheme(theme) {
                BackHandler(enabled = screen != Screen.Library && screen != Screen.Welcome) { screen = Screen.Library }
                LaunchedEffect(pendingScreen) {
                    val next = pendingScreen ?: return@LaunchedEffect
                    awaitFrame()
                    screen = next
                    pendingScreen = null
                }
                if (screen != Screen.Welcome) CheckServers(app.servers)
                ServerSignInDialog(app.servers)
                AnkiStatus(enabled = screen != Screen.Welcome && app.prefs.ankiEnabled) {
                AnimatedContent(
                    targetState = screen,
                    // the same transitions as the desktop app, from Motion, except into the player:
                    // the video's surface can't fade in with it, so the player opens under the library
                    transitionSpec = {
                        when {
                            targetState is Screen.Player -> Motion.intoPlayerUnder()
                            initialState is Screen.Player -> Motion.outOfPlayer()
                            // library and settings: neither slides, one dissolves into the other
                            else -> Motion.crossfade()
                        }
                    },
                    label = "screen",
                ) { animatedScreen ->
                // Video controls and time axes keep their physical left-to-right order.
                val direction = if (animatedScreen is Screen.Player) LayoutDirection.Ltr else InterfaceLanguage.direction
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    when (val s = animatedScreen) {
                        Screen.Welcome -> Onboarding(app, onFinish = {
                            app.prefs.onboarded = true
                            screen = Screen.Library
                        })
                        Screen.Library -> LibraryScreen(
                            app = app,
                            onOpenVideo = { video -> screen = Screen.Player(video) },
                            onOpenSettings = { screen = Screen.Settings() },
                            onOpenServerSettings = { screen = Screen.Settings(servers = true) },
                        )
                        is Screen.Settings -> SettingsScreen(app = app, onBack = { screen = Screen.Library }, showServers = s.servers)
                        is Screen.Player -> {
                            PlayerScreen(
                                app = app,
                                video = s.video,
                                onBack = { screen = Screen.Library },
                                onNextEpisode = { switchTo(Screen.Player(it)) },
                            )
                        }
                    }
                }
                }
                }
            }
        }
    }

    /**
     * While the shoulder triggers are on, Nubia's game service also injects screen taps at the
     * points it has mapped for games. Those come from a virtual device rather than the
     * touchscreen, so they can be dropped; the trigger reader already handles the presses.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (ShoulderTriggers.running.value && event.isInjected()) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                (application as App).logError(
                    "ignored injected tap at (${event.x.toInt()}, ${event.y.toInt()}) device=${event.deviceId}",
                    Throwable("trace"),
                )
            }
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    private fun MotionEvent.isInjected(): Boolean =
        deviceId <= 0 || device == null || device.isVirtual

    /** Put away off the player: the moment a downloaded update can go in without interrupting anything. */
    override fun onStop() {
        super.onStop()
        val updater = (application as App).updater
        if (screen !is Screen.Player && updater.state.value is AppUpdateState.Ready && updater.installsSilently) {
            updater.install(this)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Fullscreen everywhere; the bars come back with a swipe from the edge. */
    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    /** "Open with" from a file manager or another app. */
    private fun handleViewIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        val video = when (uri.scheme) {
            "content" -> LibraryFile.single(this, uri)
            "file" -> uri.path?.let { LibraryFile.of(File(it)) }
            else -> null
        } ?: return
        switchTo(Screen.Player(PlayerVideo.Local(video, siblingsOf(uri))))
    }

    /** Sidecar subtitles need the folder listing, which only file:// paths allow here. */
    private fun siblingsOf(uri: Uri): List<LibraryFile> {
        if (uri.scheme != "file") return emptyList()
        val parent = uri.path?.let { File(it).parentFile } ?: return emptyList()
        return parent.listFiles()?.map { LibraryFile.of(it) }.orEmpty()
    }

    private fun switchTo(target: Screen) {
        if (screen is Screen.Player) {
            screen = Screen.Library
            pendingScreen = target
        } else {
            screen = target
        }
    }
}
