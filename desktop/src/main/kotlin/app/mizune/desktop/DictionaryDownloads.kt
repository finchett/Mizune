package app.mizune.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryCatalog.Entry
import app.mizune.dictionary.DictionaryInfo
import app.mizune.ui.languageName
import app.mizune.ui.detail
import app.mizune.ui.label
import app.mizune.ui.suggestedDictionary
import app.mizune.ui.tr
import app.mizune.ui.downloadSize

/** Same choice, sizes and progress in setup and Settings. Changing the suggestion doesn't
 * hide a running download or a failed one that needs retrying. */
@Composable
internal fun DictionaryDownloads(app: DesktopApp, installed: List<DictionaryInfo>, setup: Boolean) {
    val installs by app.catalogInstalls.collectAsState()
    val editions = DictionaryCatalog.JMDICT
    val suggestion = suggestedDictionary(app.settings.peekLanguage, app.settings.displayLanguage)
    var selected by remember(suggestion) { mutableStateOf(suggestion) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("Download definitions in"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Select(selected.languageName(), editions.map { it.languageName() }, { selected = editions[it] })
    }
    val entries = buildList {
        add(selected)
        if (selected != DictionaryCatalog.ENGLISH) add(DictionaryCatalog.ENGLISH)
        addAll(editions.filter { entry ->
            val state = installs[entry.id]
            state != null && state != DesktopApp.CatalogInstall.Done && entry !in this
        })
        addAll(if (setup) DictionaryCatalog.DEFAULTS else DictionaryCatalog.ENTRIES)
    }
    for (entry in entries) {
        val existing = DictionaryCatalog.installed(entry, installed)
        if (!setup && existing != null && entry != selected) continue
        Divider()
        DictionaryRow(
            name = entry.label(),
            detail = entry.detail(fallback = entry == DictionaryCatalog.ENGLISH && entry != selected),
            badge = null,
        ) {
            val scheme = MaterialTheme.colorScheme
            val small = MaterialTheme.typography.bodySmall
            val fetch = { app.installFromCatalog(entry) }
            if (existing != null) {
                Text(
                    if (existing.enabled) tr("Installed") else tr("Turned off"),
                    style = small, color = if (existing.enabled) scheme.primary else scheme.onSurfaceVariant,
                )
            } else when (val state = installs[entry.id]) {
                null, DesktopApp.CatalogInstall.Done -> {
                    TextAction(
                        tr("Download · {0} MB", entry.downloadSize()),
                        color = scheme.primary, style = small, onClick = fetch,
                    )
                }
                DesktopApp.CatalogInstall.Queued ->
                    Text(tr("Waiting…"), style = small, color = scheme.onSurfaceVariant)
                is DesktopApp.CatalogInstall.Downloading -> Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Downloading"), style = small, color = scheme.onSurfaceVariant)
                    LinearProgressIndicator(
                        progress = { state.fraction },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = scheme.primary,
                        trackColor = scheme.primary.copy(alpha = 0.15f),
                        drawStopIndicator = {},
                    )
                }
                is DesktopApp.CatalogInstall.Importing ->
                    Text(tr("Installing… {0}", state.terms), style = small, color = scheme.onSurfaceVariant)
                is DesktopApp.CatalogInstall.Failed -> Column(horizontalAlignment = Alignment.End) {
                    Text(tr("Download failed"), style = small, color = scheme.error)
                    TextAction(tr("Try again"), color = scheme.primary, style = small, onClick = fetch)
                }
            }
        }
    }
}
