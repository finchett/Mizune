package app.mizune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.mizune.subs.sources.SubtitleSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The subtitle sources added, and the way to add one. */
@Composable
fun SubtitleSourcesSection(sources: SubtitleSources, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SubtitleSource?>(null) }
    var tagging by remember { mutableStateOf<SubtitleSource?>(null) }
    LaunchedEffect(sources.sources.map { it.id }) { withContext(Dispatchers.IO) { sources.check() } }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSection(tr("Subtitle sources")) {
            if (sources.sources.isEmpty()) {
                SettingRow(tr("No subtitle sources"), tr("Add a site you have an account on to look for subtitles there."))
            }
            sources.sources.forEachIndexed { i, source ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                val problem = sources.problem(source)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(source.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            problem ?: (listOf(source.address) + source.tags).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = if (problem == null) FontFamily.Monospace else null,
                            color = if (problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.warningInk,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(onClick = { tagging = source }) { Text(tr("Tags…")) }
                        OutlinedButton(onClick = { removing = source }) { Text(tr("Remove…")) }
                    }
                }
            }
            // the footer strip that adds one, as the servers have
            Text(
                tr("+ Add a source…"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                    .clickable { adding = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
        Text(
            SUBTITLE_SOURCES_NOTE + tr(" To choose a subtitle file yourself, whatever its name, use Add subtitles in the player's options."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    tagging?.let { EditSubtitleTagsDialog(sources, it, PhoneSignInViews) { tagging = null } }
    if (adding) AddSubtitleSourceDialog(sources, PhoneSignInViews) { adding = false }
    removing?.let { source ->
        RemoveSubtitleSourceDialog(source, PhoneSignInViews, onDismiss = { removing = null }) {
            removing = null
            scope.launch(Dispatchers.IO) { sources.remove(source) }
        }
    }
}
