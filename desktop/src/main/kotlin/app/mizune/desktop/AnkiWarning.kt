package app.mizune.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.anki.AnkiConnect
import app.mizune.browser.ExtensionEngine.AnkiStart
import app.mizune.ui.Cog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AnkiProblem(val message: String) {
    Closed("Anki isn't running"),
    Unreachable("AnkiConnect isn't responding"),
}

internal class AnkiWarning(val problem: AnkiProblem, val action: String, val retry: () -> Unit)

internal val LocalAnkiWarning = compositionLocalOf<AnkiWarning?> { null }

@Composable
internal fun rememberAnkiWarning(
    url: String?,
    focused: Boolean = LocalWindowInfo.current.isWindowFocused,
    version: (String) -> Int = { AnkiConnect(it).version() },
    running: () -> Boolean = AnkiLauncher::running,
    open: () -> AnkiStart = AnkiLauncher::open,
): AnkiWarning? {
    if (url == null) return null
    var problem by remember(url) { mutableStateOf<AnkiProblem?>(null) }
    var refresh by remember(url) { mutableIntStateOf(0) }
    var opening by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Check at startup and on request even if a popup has focus. Pause polling in the background.
    var checked by remember(url) { mutableIntStateOf(-1) }
    LaunchedEffect(url, focused, refresh) {
        if (!focused && checked == refresh) return@LaunchedEffect
        checked = refresh
        do {
            problem = withContext(Dispatchers.IO) {
                when {
                    runCatching { version(url) > 0 }.getOrDefault(false) -> null
                    // A custom address may belong to another machine.
                    url == AnkiConnect.DEFAULT_URL && runCatching(running).getOrNull() == false -> AnkiProblem.Closed
                    else -> AnkiProblem.Unreachable
                }
            }
            if (problem != AnkiProblem.Closed) failed = false
            if (focused) delay(if (problem == null) 30_000 else 5_000)
        } while (focused)
    }
    val current = problem ?: return null
    if (current == AnkiProblem.Unreachable) return AnkiWarning(current, "Retry") { refresh++ }
    val label = when {
        opening -> "Opening…"
        failed -> "Try again"
        else -> "Open Anki"
    }
    return AnkiWarning(current, label) {
        if (!opening) {
            opening = true
            scope.launch {
                failed = withContext(Dispatchers.IO) {
                    runCatching(open).getOrDefault(AnkiStart.NotFound) == AnkiStart.NotFound
                }
                if (!failed) delay(1_500)
                opening = false
                refresh++
            }
        }
    }
}

private val Amber = Color(0xFFE6A035)

/** Text that warns: something isn't working, or wasn't accepted. */
internal val ColorScheme.warningInk: Color
    get() = if (surface.luminance() > 0.5f) Color(0xFF875000) else Color(0xFFFFCA75)

@Composable
internal fun SettingsCog(color: Color) {
    Box {
        Cog(color)
        if (LocalAnkiWarning.current != null) WarningDot(Modifier.align(Alignment.TopEnd))
    }
}

/** The amber dot at the corner of a header icon when something behind it isn't working. */
@Composable
internal fun WarningDot(modifier: Modifier = Modifier) =
    Box(modifier.offset(3.dp, (-3).dp).size(6.dp).background(Amber, CircleShape))

@Composable
internal fun AnkiBanner(warning: AnkiWarning, onSettings: (() -> Unit)? = null) {
    val ink = MaterialTheme.colorScheme.warningInk
    val link = if (onSettings == null) Modifier else Modifier.clickable(onClick = onSettings).pointerHoverIcon(PointerIcon.Hand)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Amber.copy(alpha = 0.12f))
            .then(link).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(warning.problem.message, Modifier.weight(1f).padding(end = 8.dp), color = ink, fontSize = 13.sp)
        if (onSettings != null) Text("›", color = ink, fontSize = 18.sp)
        else SmallButton(warning.action, warning.retry)
    }
}
