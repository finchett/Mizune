package app.mizune.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import app.mizune.App
import app.mizune.dictionary.CatalogDictionaries
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryInfo
import app.mizune.dictionary.YomitanImporter
import app.mizune.triggers.ShoulderTriggers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(app: App, onBack: () -> Unit, showServers: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ankiSection = remember { BringIntoViewRequester() }
    val serverSection = remember { BringIntoViewRequester() }
    // come to from a server icon's menu
    LaunchedEffect(Unit) {
        if (showServers) {
            withFrameNanos { }
            serverSection.bringIntoView()
        }
    }
    var dictionaries by remember { mutableStateOf<List<DictionaryInfo>>(emptyList()) }
    var frequencyIds by remember { mutableStateOf<Set<Long>?>(null) }
    var importing by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<DictionaryInfo?>(null) }
    var showAdvanced by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val (list, ids) = withContext(Dispatchers.IO) {
            app.dictionaryDatabase.dictionaries() to app.dictionaryDatabase.frequencyDictionaryIds()
        }
        dictionaries = list
        frequencyIds = ids
    }
    val setupStatus by CatalogDictionaries.status.collectAsState()
    val installs by CatalogDictionaries.installs.collectAsState()
    // (read again as each download lands, which only its state going to Done says)
    LaunchedEffect(setupStatus, installs.count { it.value == CatalogDictionaries.Install.Done }) { refresh() }

    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "dictionary.zip"
        importing = tr("Importing {0}…", name)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    synchronized(CatalogDictionaries.imports) {
                        val info = YomitanImporter(app.dictionaryDatabase).import(name, { progress ->
                            importing = tr("Importing {0}… {1} terms", name, progress.terms)
                        }) {
                            context.contentResolver.openInputStream(uri)
                                ?: throw YomitanImporter.ImportException(tr("Could not open {0}", name))
                        }
                        DictionaryCatalog.place(app.dictionaryDatabase, info)
                    }
                }
            }
            importing = null
            result.onFailure { importError = it.message ?: it.toString() }
            refresh()
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .safeDrawingPadding()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = 780.dp).fillMaxWidth().padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = CircleShape,
                        modifier = Modifier.clickable(onClick = onBack),
                    ) {
                        Text(
                            tr("‹  Library"),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(tr("Settings"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }

                LocalAnkiWarning.current?.let { warning ->
                    AnkiBanner(warning) { scope.launch { ankiSection.bringIntoView() } }
                }

                SettingsSection(tr("Appearance")) {
                    // the desktop's picker: each family light beside dark, then Auto, Light or Dark
                    CompositionLocalProvider(LocalMenuRowHeight provides 40.dp) {
                        ThemePicker(
                            app.appearance.family,
                            app.appearance.mode,
                            app.appearance::updateFamily,
                            app.appearance::updateMode,
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                            columns = 3,
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = tr("Rounded corners"),
                        description = tr("Show the video and study panel as rounded cards."),
                        initial = app.appearance.roundedCorners,
                    ) { app.appearance.updateRoundedCorners(it) }
                }

                SettingsSection(tr("Library")) {
                    var folderName by remember { mutableStateOf(libraryFolderName(context, app.prefs.libraryTreeUri)) }
                    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                        if (uri != null) {
                            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            app.prefs.libraryTreeUri = uri.toString()
                            // the folder you were last in belongs to the old library
                            app.prefs.libraryPath = null
                            folderName = libraryFolderName(context, uri.toString())
                        }
                    }
                    var removingFolder by remember { mutableStateOf(false) }
                    SettingRow(
                        title = tr("Media folder"),
                        description = folderName ?: tr("No folder chosen"),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { pickFolder.launch(null) }) {
                                Text(if (folderName == null) tr("Choose…") else tr("Change…"))
                            }
                            if (folderName != null) OutlinedButton(onClick = { removingFolder = true }) { Text(tr("Remove…")) }
                        }
                    }
                    if (removingFolder) {
                        RemoveFolderDialog(onDismiss = { removingFolder = false }) {
                            removingFolder = false
                            app.prefs.removeLibraryRoot()
                            folderName = null
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = tr("Number the episodes"),
                        description = tr("Shows each video's place in its folder on its card."),
                        initial = app.prefs.episodeNumbers,
                    ) { app.prefs.episodeNumbers = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = tr("Tidy up names"),
                        description = tr("Hides release tags like [Group] and 1080p, and shows episodes as Episode 1."),
                        initial = app.prefs.tidyNames,
                    ) { app.prefs.tidyNames = it }
                }

                MediaServersSection(app.servers, Modifier.bringIntoViewRequester(serverSection))

                SettingsSection(tr("Viewing progress")) {
                    SettingSwitchRow(
                        title = tr("Continue watching"),
                        description = tr("Shows the video you stopped partway at the top of the library."),
                        initial = app.prefs.continueWatching,
                    ) { app.prefs.continueWatching = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    var showProgress by remember { mutableStateOf(app.prefs.showProgress) }
                    SettingSwitchRow(
                        title = tr("Show progress"),
                        description = tr("Shows what you've watched in the library."),
                        initial = showProgress,
                    ) { app.prefs.showProgress = it; showProgress = it }
                    // what it shows, set in from it, while it's on
                    if (showProgress) Column(Modifier.padding(start = 20.dp)) {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SettingSwitchRow(
                            title = tr("Checkmarks"),
                            description = tr("On watched videos, and on folders once every video in them is watched."),
                            initial = app.prefs.progressChecks,
                        ) { app.prefs.progressChecks = it }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SettingSwitchRow(
                            title = tr("Video progress"),
                            description = tr("A line along the foot of a video's picture, as far as you've got."),
                            initial = app.prefs.videoProgress,
                        ) { app.prefs.videoProgress = it }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SettingSwitchRow(
                            title = tr("Folder progress"),
                            description = tr("A slice for each video along the foot of a folder's picture."),
                            initial = app.prefs.folderProgress,
                        ) { app.prefs.folderProgress = it }
                    }
                }

                SettingsSection(tr("Playback")) {
                    SettingSwitchRow(
                        title = tr("Stop at the end of each line"),
                        description = tr("Pause when a line finishes. Double-tap the study panel to toggle it while watching."),
                        initial = app.prefs.autoPause,
                    ) { app.prefs.autoPause = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = tr("Pause while looking up words"),
                        description = tr("Tapping a word pauses the video."),
                        initial = app.prefs.pauseOnLookup,
                    ) { app.prefs.pauseOnLookup = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = tr("Copy each line to the clipboard"),
                        description = tr("For using another dictionary app alongside the player."),
                        initial = app.prefs.copyLines,
                    ) { app.prefs.copyLines = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    var size by remember { mutableStateOf(app.prefs.subtitleSize) }
                    SettingRow(tr("Subtitle size"), "${size.toInt()} pt")
                    Slider(
                        value = size,
                        valueRange = 16f..44f,
                        onValueChange = { size = it },
                        onValueChangeFinished = { app.prefs.subtitleSize = size },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Box(
                        Modifier
                            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
                            .fillMaxWidth()
                            .height(96.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF16181C)),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Text(
                            "今日はいい天気ですね",
                            color = Color.White,
                            fontSize = size.sp,
                            lineHeight = (size * 1.2f).sp,
                            maxLines = 1,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingRow(tr("Player tutorial"), tr("The short tour of the gestures shown the first time you open a video.")) {
                        OutlinedButton(onClick = { app.prefs.gestureGuideSeen = false }) { Text(tr("Show again")) }
                    }
                }

                SubtitleSourcesSection(app.subtitleSources)

                SettingsSection(tr("Languages")) {
                    SettingRow(tr("Interface language")) { InterfaceLanguagePicker(app) }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    LanguageRow(
                        title = tr("Study language"),
                        selected = app.prefs.targetLanguage,
                        allowNone = false,
                    ) { it?.let { code -> app.prefs.targetLanguage = code } }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    LanguageRow(
                        title = tr("Peek language"),
                        description = tr("Hold the line to show subtitles in this language."),
                        note = { code -> code?.let(::peekLanguageNote) },
                        selected = app.prefs.peekLanguage,
                        allowNone = true,
                    ) { app.prefs.peekLanguage = it }
                }

                SettingsSection(tr("Word lookup")) {
                    val simple = tr("Simple lookup")
                    val full = tr("Full dictionary")
                    val modes = listOf(simple, full)
                    var simplePanel by remember { mutableStateOf(app.prefs.simpleLookup) }
                    var simplePopup by remember { mutableStateOf(app.prefs.simplePopupLookup) }
                    ChoiceRow(tr("Study panel"), if (simplePanel) simple else full, modes, tr("Swipe up in the panel for the dictionary or down from the top for simple lookup.")) {
                        simplePanel = it == simple
                        app.prefs.simpleLookup = simplePanel
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ChoiceRow(tr("Fullscreen popup"), if (simplePopup) simple else full, modes) {
                        simplePopup = it == simple
                        app.prefs.simplePopupLookup = simplePopup
                    }
                }

                SettingsSection(tr("Dictionaries")) {
                    if (dictionaries.isEmpty()) {
                        SettingRow(tr("No dictionaries yet"), tr("Download a dictionary or import a Yomitan zip below."))
                    }
                    dictionaries.forEachIndexed { index, dict ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        DictionaryRow(
                            dict = dict,
                            isFirst = index == 0,
                            isLast = index == dictionaries.lastIndex,
                            onMove = { direction ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { app.dictionaryDatabase.move(dict.id, direction) }
                                    refresh()
                                }
                            },
                            onEnabled = { enabled ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { app.dictionaryDatabase.setEnabled(dict.id, enabled) }
                                    refresh()
                                }
                            },
                            onRemove = { confirmDelete = dict },
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            tr("Yomitan and Rikaitan dictionaries work here: Jitendex, JMdict, frequency lists, pitch accent. The ones higher up appear first in results."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val status = setupStatus ?: importing
                        if (status != null) {
                            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            Button(
                                // (one import at a time)
                                enabled = installs.values.none { CatalogDictionaries.underWay(it) },
                                onClick = {
                                    pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                                },
                            ) { Text(tr("Import dictionary (.zip)")) }
                        }
                    }
                }

                val frequencies = dictionaries.filter { frequencyIds?.contains(it.id) == true }
                val needsList = frequencyIds != null && frequencies.isEmpty()
                val jpdb = DictionaryCatalog.JPDB
                DictionaryChoices(app, setup = false, hideFrequency = needsList, installed = dictionaries)

                SettingsSection(tr("Word highlighting")) {
                    HighlightSettings(app, app.prefs.ankiEnabled) {
                        when {
                            needsList -> CatalogRow(jpdb, installs[jpdb.id], fallback = false, installed = null) {
                                CatalogDictionaries.install(context, app.dictionaryDatabase, listOf(jpdb))
                            }
                            frequencies.isNotEmpty() && frequencies.none { it.enabled } -> {
                                val list = frequencies.first()
                                SettingRow(list.title, tr("Enable a frequency list to colour words and rank them for lookup.")) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { app.dictionaryDatabase.setEnabled(list.id, true) }
                                            refresh()
                                        }
                                    }) { Text(tr("Enable")) }
                                }
                            }
                        }
                    }
                }

                SettingsSection(tr("Anki"), Modifier.bringIntoViewRequester(ankiSection)) {
                    AnkiSettings(app)
                }

                SettingsSection(tr("Updates")) {
                    SettingSwitchRow(
                        title = tr("Update automatically"),
                        description = tr("Downloads new versions in the background, over connections that aren't metered."),
                        initial = app.prefs.autoUpdate,
                    ) {
                        app.prefs.autoUpdate = it
                        app.updater.checkNow()
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = tr("Show updates in the header"),
                        description = tr("A new version shows at the top of the library, as well as here."),
                        initial = app.prefs.updatesInHeader,
                    ) { app.prefs.updatesInHeader = it }
                }

                SettingsSection(tr("Privacy")) {
                    SettingSwitchRow(
                        title = tr("Send anonymous usage counts"),
                        description = tr("Once a day: a random id for this install, your Android version and the app's. Nothing you watch or look up."),
                        initial = app.prefs.usageStats,
                    ) { app.prefs.usageStats = it }
                }

                SettingsSection(
                    title = tr("Advanced"),
                    trailing = {
                        TextButton(onClick = { showAdvanced = !showAdvanced }) {
                            Text(if (showAdvanced) tr("Hide") else tr("Show"))
                        }
                    },
                ) {
                    if (!showAdvanced) {
                        SettingRow(tr("Shoulder triggers"), tr("For RedMagic phones, via Shizuku."))
                    }
                    AnimatedVisibility(showAdvanced) {
                        Column { ShoulderTriggerSettings(app) }
                    }
                }

                val version = remember {
                    runCatching {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    }.getOrNull() ?: ""
                }
                val update by app.updater.state.collectAsState()
                AppFooter(version, update) { UpdatePill(app) }

                Text(
                    tr("JMdict, © Electronic Dictionary Research and Development Group, used under CC BY-SA 4.0 (edrdg.org/edrdg/licence.html). Yomitan conversion by Yomitan Import. Playback: libmpv via mpv-android."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }

    confirmDelete?.let { dict ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(tr("Remove {0}?", dict.title)) },
            text = { Text(tr("You can import it again later.")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        withContext(Dispatchers.IO) { app.dictionaryDatabase.delete(dict.id) }
                        refresh()
                    }
                }) { Text(tr("Remove")) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(tr("Cancel")) } },
        )
    }
    importError?.let { message ->
        AlertDialog(
            onDismissRequest = { importError = null },
            title = { Text(tr("Import failed")) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { importError = null }) { Text(tr("OK")) } },
        )
    }
}

/** A dictionary that can be downloaded: its size and a button, or how the download's getting on. */
@Composable
internal fun CatalogRow(entry: DictionaryCatalog.Entry, state: CatalogDictionaries.Install?, fallback: Boolean, installed: DictionaryInfo?, onDownload: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.label(), style = MaterialTheme.typography.titleSmall)
            Text(entry.detail(fallback), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val status = if (installed != null) {
                if (installed.enabled) tr("Installed") else tr("Turned off")
            } else when (state) {
                null, CatalogDictionaries.Install.Done -> tr("{0} MB, from its maker", entry.downloadSize())
                CatalogDictionaries.Install.Queued -> tr("Waiting its turn…")
                is CatalogDictionaries.Install.Downloading -> tr("Downloading… {0}%", (state.fraction * 100).toInt())
                is CatalogDictionaries.Install.Importing -> tr("Installing… {0}", "%,d".format(state.terms))
                is CatalogDictionaries.Install.Failed -> tr("Couldn't download")
            }
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    state is CatalogDictionaries.Install.Failed -> MaterialTheme.colorScheme.error
                    CatalogDictionaries.underWay(state) -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        if (installed == null && !CatalogDictionaries.underWay(state)) {
            TextButton(onClick = onDownload) {
                Text(if (state is CatalogDictionaries.Install.Failed) tr("Try again") else tr("Download"))
            }
        }
    }
}

@Composable
private fun DictionaryRow(
    dict: DictionaryInfo,
    isFirst: Boolean,
    isLast: Boolean,
    onMove: (Int) -> Unit,
    onEnabled: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.padding(end = 10.dp)) {
            CompactButton("↑", enabled = !isFirst) { onMove(-1) }
            Spacer(Modifier.height(3.dp))
            CompactButton("↓", enabled = !isLast) { onMove(1) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(dict.title, style = MaterialTheme.typography.titleSmall)
            Text(
                buildString {
                    if (dict.termCount > 0) append(tr("{0} terms", "%,d".format(dict.termCount)))
                    if (dict.metaCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(tr("{0} frequency/pitch", "%,d".format(dict.metaCount)))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = dict.enabled, onCheckedChange = onEnabled)
        TextButton(onClick = onRemove) { Text(tr("Remove")) }
    }
}

@Composable
private fun CompactButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (enabled) 1f else 0.4f),
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.size(width = 30.dp, height = 22.dp).clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Shoulder triggers need Shizuku, so this shows what's still missing and can test them live. */
@Composable
private fun ShoulderTriggerSettings(app: App) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(app.prefs.shoulderTriggers) }
    var status by remember { mutableStateOf(ShoulderTriggers.status(context)) }
    var testing by remember { mutableStateOf(false) }
    val lastPress by ShoulderTriggers.lastPress.collectAsState()
    val running by ShoulderTriggers.running.collectAsState()

    LaunchedEffect(Unit) {
        while (true) {
            status = ShoulderTriggers.status(context)
            delay(1000)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (testing) {
                ShoulderTriggers.testMode = false
                ShoulderTriggers.stop()
            }
        }
    }

    Column {
        SettingRow(
            title = tr("Shoulder triggers change lines"),
            description = tr("RedMagic's triggers: left for the previous line, right for the next. The phone only powers them in Game Space, so the app switches them on itself through Shizuku."),
        ) {
            Switch(checked = enabled, onCheckedChange = { enabled = it; app.prefs.shoulderTriggers = it })
        }
        if (!enabled) return@Column

        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (status) {
                ShoulderTriggers.Status.NotInstalled -> {
                    Text(tr("Shizuku isn't installed."), color = MaterialTheme.colorScheme.secondary)
                    Text(
                        tr("Shizuku is a free app that grants adb-level access. Install it, open it and follow its wireless-debugging steps, then come back. Everything else works without it."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ShoulderTriggers.Status.NotRunning -> {
                    Text(tr("Shizuku isn't running."), color = MaterialTheme.colorScheme.secondary)
                    Text(
                        tr("It stops whenever the phone restarts, so start it again after a reboot. This app's permission is remembered."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = {
                        context.packageManager.getLaunchIntentForPackage(ShoulderTriggers.SHIZUKU_PACKAGE)
                            ?.let(context::startActivity)
                    }) { Text(tr("Open Shizuku")) }
                }
                ShoulderTriggers.Status.NeedsPermission -> {
                    Text(tr("Shizuku is running; allow this app to use it."), color = MaterialTheme.colorScheme.secondary)
                    OutlinedButton(onClick = {
                        ShoulderTriggers.requestPermission { granted ->
                            if (granted) status = ShoulderTriggers.Status.Ready
                        }
                    }) { Text(tr("Grant access")) }
                }
                ShoulderTriggers.Status.Ready -> {
                    Text(
                        tr("Ready. The triggers work while a video is open, and switch off when you leave it."),
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = {
                            testing = !testing
                            ShoulderTriggers.testMode = testing
                            if (testing) ShoulderTriggers.start(context) else ShoulderTriggers.stop()
                        }) { Text(if (testing) tr("Stop test") else tr("Test triggers")) }
                        if (testing) {
                            Text(
                                when {
                                    lastPress != null -> tr("Pressed: {0}", lastPress)
                                    running -> tr("Press a trigger…")
                                    else -> tr("Starting…")
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The name of the library folder behind a tree URI, or null when there isn't one. */
internal fun libraryFolderName(context: android.content.Context, treeUri: String?): String? {
    val uri = treeUri ?: return null
    return runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uri))?.takeIf { it.canRead() }?.name }
        .getOrNull() ?: Uri.parse(uri).lastPathSegment
}
