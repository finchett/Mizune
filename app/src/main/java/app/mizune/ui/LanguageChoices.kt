package app.mizune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mizune.App
import app.mizune.dictionary.CatalogDictionaries
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun InterfaceLanguagePicker(app: App) {
    var open by remember { mutableStateOf(false) }
    val system = tr("System") + " · " + InterfaceLanguage.options.getValue(app.prefs.deviceLanguage)
    val options = mapOf<String?, String>(null to system) + InterfaceLanguage.options
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.widthIn(max = 184.dp)) {
            Text((options[app.prefs.uiLanguage] ?: system) + "  ▾", maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            options.forEach { (code, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    open = false
                    app.prefs.uiLanguage = code
                })
            }
        }
    }
}

@Composable
internal fun DictionaryChoices(app: App, setup: Boolean, hideFrequency: Boolean = false, installed: List<DictionaryInfo>? = null) {
    val installs by CatalogDictionaries.installs.collectAsState()
    var downloaded by remember { mutableStateOf<List<DictionaryInfo>>(emptyList()) }
    if (setup) LaunchedEffect(installs.count { it.value == CatalogDictionaries.Install.Done }) {
        downloaded = withContext(Dispatchers.IO) { app.dictionaryDatabase.dictionaries() }
    }
    val suggestion = suggestedDictionary(app.prefs.peekLanguage, InterfaceLanguage.current)
    var selected by remember(suggestion) { mutableStateOf(suggestion) }
    val editions = DictionaryCatalog.JMDICT
    SettingsSection(tr(if (setup) "Dictionaries" else "More dictionaries")) {
        ChoiceRow(tr("Download definitions in"), selected.languageName(), editions.map { it.languageName() }) { label ->
            selected = editions.first { it.languageName() == label }
        }
        val entries = buildList {
            add(selected)
            if (selected != DictionaryCatalog.ENGLISH) add(DictionaryCatalog.ENGLISH)
            addAll(editions.filter { it !in this && installs[it.id]?.let { state -> state != CatalogDictionaries.Install.Done } == true })
            addAll(if (setup) DictionaryCatalog.DEFAULTS else DictionaryCatalog.ENTRIES)
        }
        for (entry in entries) {
            if (hideFrequency && entry == DictionaryCatalog.JPDB) continue
            val existing = DictionaryCatalog.installed(entry, installed ?: downloaded)
            if (!setup && existing != null && entry != selected) continue
            HorizontalDivider()
            CatalogRow(entry, installs[entry.id], entry == DictionaryCatalog.ENGLISH && selected != entry, existing) {
                CatalogDictionaries.install(app, app.dictionaryDatabase, listOf(entry))
            }
        }
    }
}
