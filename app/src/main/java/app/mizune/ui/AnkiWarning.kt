package app.mizune.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.mizune.anki.AnkiDroid
import app.mizune.anki.AnkiProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal class AnkiWarning(val problem: AnkiProblem, val retry: () -> Unit)

internal val LocalAnkiWarning = compositionLocalOf<AnkiWarning?> { null }

@Composable
internal fun AnkiStatus(enabled: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var problem by remember(enabled) { mutableStateOf<AnkiProblem?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(enabled, lifecycle, refresh) {
        if (!enabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                problem = withContext(Dispatchers.IO) { AnkiDroid.problem(context) }
                delay(if (problem == null) 30_000 else 5_000)
            }
        }
    }
    val warning = remember(problem) { problem?.let { AnkiWarning(it) { refresh++ } } }
    CompositionLocalProvider(LocalAnkiWarning provides warning, content = content)
}

internal val Amber = Color(0xFFE6A035)

@Composable
internal fun SettingsCog(color: Color, diameter: Dp) {
    Box {
        Cog(color, diameter)
        if (LocalAnkiWarning.current != null) {
            Box(Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(8.dp).background(Amber, CircleShape))
        }
    }
}

@Composable
internal fun AnkiBanner(warning: AnkiWarning, onSettings: (() -> Unit)? = null) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { warning.retry() }
    val ink = if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF875000) else Color(0xFFFFCA75)
    val problem = warning.problem
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Amber.copy(alpha = 0.12f))
            .clickable {
                if (onSettings != null) onSettings()
                else when (problem) {
                    AnkiProblem.Missing -> context.getAnkiDroid()
                    AnkiProblem.Permission -> permission.launch(AnkiDroid.PERMISSION)
                    AnkiProblem.Unreachable -> warning.retry()
                }
            }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tr(problem.message), Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium, color = ink)
        if (onSettings != null) Text("›", style = MaterialTheme.typography.titleLarge, color = ink)
        else Text(tr(problem.action), style = MaterialTheme.typography.labelLarge, color = ink)
    }
}
