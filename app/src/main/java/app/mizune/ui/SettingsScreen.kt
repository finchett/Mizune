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
import app.mizune.dictionary.BundledDictionaries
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
    val setupStatus by BundledDictionaries.status.collectAsState()
    val installs by CatalogDictionaries.installs.collectAsState()
    // (read again as each download lands, which only its state going to Done says)
    LaunchedEffect(setupStatus, installs.count { it.value == CatalogDictionaries.Install.Done }) { refresh() }

    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "dictionary.zip"
        importing = "Importing $name…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    YomitanImporter(app.dictionaryDatabase).import(name, { progress ->
                        importing = "Importing $name… ${progress.terms} terms"
                    }) {
                        context.contentResolver.openInputStream(uri)
                            ?: throw YomitanImporter.ImportException("Could not open $name")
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
                            "‹  Library",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }

                LocalAnkiWarning.current?.let { warning ->
                    AnkiBanner(warning) { scope.launch { ankiSection.bringIntoView() } }
                }

                SettingsSection("Appearance") {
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
                        title = "Rounded corners",
                        description = "Show the video and study panel as rounded cards.",
                        initial = app.appearance.roundedCorners,
                    ) { app.appearance.updateRoundedCorners(it) }
                }

                SettingsSection("Library") {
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
                        title = "Media folder",
                        description = folderName ?: "No folder chosen",
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { pickFolder.launch(null) }) {
                                Text(if (folderName == null) "Choose…" else "Change…")
                            }
                            if (folderName != null) OutlinedButton(onClick = { removingFolder = true }) { Text("Remove…") }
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
                        title = "Number the episodes",
                        description = "Shows each video's place in its folder on its card.",
                        initial = app.prefs.episodeNumbers,
                    ) { app.prefs.episodeNumbers = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = "Tidy up names",
                        description = "Hides release tags like [Group] and 1080p, and shows episodes as Episode 1.",
                        initial = app.prefs.tidyNames,
                    ) { app.prefs.tidyNames = it }
                }

                MediaServersSection(app.servers, Modifier.bringIntoViewRequester(serverSection))

                SettingsSection("Watching") {
                    SettingSwitchRow(
                        title = "Continue watching",
                        description = "Shows the video you stopped partway at the top of the library.",
                        initial = app.prefs.continueWatching,
                    ) { app.prefs.continueWatching = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    var showProgress by remember { mutableStateOf(app.prefs.showProgress) }
                    SettingSwitchRow(
                        title = "Show progress",
                        description = "Shows what you've watched in the library.",
                        initial = showProgress,
                    ) { app.prefs.showProgress = it; showProgress = it }
                    // what it shows, set in from it, while it's on
                    if (showProgress) Column(Modifier.padding(start = 20.dp)) {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SettingSwitchRow(
                            title = "Checkmarks",
                            description = "On watched videos, and on folders once every video in them is watched.",
                            initial = app.prefs.progressChecks,
                        ) { app.prefs.progressChecks = it }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SettingSwitchRow(
                            title = "Video progress",
                            description = "A line along the foot of a video's picture, as far as you've got.",
                            initial = app.prefs.videoProgress,
                        ) { app.prefs.videoProgress = it }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SettingSwitchRow(
                            title = "Folder progress",
                            description = "A slice for each video along the foot of a folder's picture.",
                            initial = app.prefs.folderProgress,
                        ) { app.prefs.folderProgress = it }
                    }
                }

                SettingsSection("Playback") {
                    SettingSwitchRow(
                        title = "Stop at the end of each line",
                        description = "Pause when a line finishes. Double-tap the study panel to toggle it while watching.",
                        initial = app.prefs.autoPause,
                    ) { app.prefs.autoPause = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = "Pause while looking up words",
                        description = "Tapping a word pauses the video.",
                        initial = app.prefs.pauseOnLookup,
                    ) { app.prefs.pauseOnLookup = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = "Copy each line to the clipboard",
                        description = "For using another dictionary app alongside the player.",
                        initial = app.prefs.copyLines,
                    ) { app.prefs.copyLines = it }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    var size by remember { mutableStateOf(app.prefs.subtitleSize) }
                    SettingRow("Subtitle size", "${size.toInt()} pt")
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
                    SettingRow("Player tutorial", "The short tour of the gestures shown the first time you open a video.") {
                        OutlinedButton(onClick = { app.prefs.gestureGuideSeen = false }) { Text("Show again") }
                    }
                }

                SubtitleSourcesSection(app.subtitleSources)

                SettingsSection("Languages") {
                    LanguageRow(
                        title = "Studying",
                        selected = app.prefs.targetLanguage,
                        allowNone = false,
                    ) { it?.let { code -> app.prefs.targetLanguage = code } }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    LanguageRow(
                        title = "Peek language",
                        description = "Hold the line to show subtitles in this language.",
                        note = { code -> code?.let(::peekLanguageNote) },
                        selected = app.prefs.peekLanguage,
                        allowNone = true,
                    ) { app.prefs.peekLanguage = it }
                }

                SettingsSection("Word lookup") {
                    val simple = "Simple lookup"
                    val full = "Full dictionary"
                    val modes = listOf(simple, full)
                    var panel by remember { mutableStateOf(if (app.prefs.simpleLookup) simple else full) }
                    var popup by remember { mutableStateOf(if (app.prefs.simplePopupLookup) simple else full) }
                    ChoiceRow("Study panel", panel, modes, "Swipe up in the panel for the dictionary or down from the top for simple lookup.") {
                        panel = it
                        app.prefs.simpleLookup = it == simple
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ChoiceRow("Fullscreen popup", popup, modes) {
                        popup = it
                        app.prefs.simplePopupLookup = it == simple
                    }
                }

                SettingsSection("Dictionaries") {
                    if (dictionaries.isEmpty()) {
                        SettingRow("No dictionaries yet", "Import a Yomitan zip below.")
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
                            "Yomitan and Rikaitan dictionaries work here: Jitendex, JMdict, frequency lists, " +
                                "pitch accent. The ones higher up appear first in results.",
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
                            ) { Text("Import dictionary (.zip)") }
                        }
                    }
                }

                val frequencies = dictionaries.filter { frequencyIds?.contains(it.id) == true }
                val needsList = frequencyIds != null && frequencies.isEmpty()
                val jpdb = DictionaryCatalog.JPDB
                // the ones worth having that aren't here, or are on their way
                val more = DictionaryCatalog.ENTRIES.filter { entry ->
                    if (entry == jpdb && needsList) return@filter false
                    CatalogDictionaries.underWay(installs[entry.id]) || DictionaryCatalog.installed(entry, dictionaries) == null
                }
                if (more.isNotEmpty()) SettingsSection("More dictionaries") {
                    more.forEachIndexed { index, entry ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        CatalogRow(entry, installs[entry.id]) {
                            CatalogDictionaries.install(context, app.dictionaryDatabase, listOf(entry))
                        }
                    }
                }

                SettingsSection("Word highlighting") {
                    HighlightSettings(app, app.prefs.ankiEnabled) {
                        when {
                            needsList -> CatalogRow(jpdb, installs[jpdb.id]) {
                                CatalogDictionaries.install(context, app.dictionaryDatabase, listOf(jpdb))
                            }
                            frequencies.isNotEmpty() && frequencies.none { it.enabled } -> {
                                val list = frequencies.first()
                                SettingRow(list.title, "Enable a frequency list to colour words and rank them for lookup.") {
                                    TextButton(onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { app.dictionaryDatabase.setEnabled(list.id, true) }
                                            refresh()
                                        }
                                    }) { Text("Enable") }
                                }
                            }
                        }
                    }
                }

                SettingsSection("Anki", Modifier.bringIntoViewRequester(ankiSection)) {
                    AnkiSettings(app)
                }

                SettingsSection("Updates") {
                    SettingSwitchRow(
                        title = "Update automatically",
                        description = "Downloads new versions in the background, over connections that aren't metered.",
                        initial = app.prefs.autoUpdate,
                    ) {
                        app.prefs.autoUpdate = it
                        app.updater.checkNow()
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    SettingSwitchRow(
                        title = "Show updates in the header",
                        description = "A new version shows at the top of the library, as well as here.",
                        initial = app.prefs.updatesInHeader,
                    ) { app.prefs.updatesInHeader = it }
                }

                SettingsSection("Privacy") {
                    SettingSwitchRow(
                        title = "Send anonymous usage counts",
                        description = "Once a day: a random id for this install, your Android version and the app's. Nothing you watch or look up.",
                        initial = app.prefs.usageStats,
                    ) { app.prefs.usageStats = it }
                }

                SettingsSection(
                    title = "Advanced",
                    trailing = {
                        TextButton(onClick = { showAdvanced = !showAdvanced }) {
                            Text(if (showAdvanced) "Hide" else "Show")
                        }
                    },
                ) {
                    if (!showAdvanced) {
                        SettingRow("Shoulder triggers", "For RedMagic phones, via Shizuku.")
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
                    "Bundled dictionary: JMdict, © Electronic Dictionary Research and Development Group, used " +
                        "under CC BY-SA 4.0 (edrdg.org/edrdg/licence.html). Yomitan conversion by rikaitan-import. " +
                        "Playback: libmpv via mpv-android.",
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
            title = { Text("Remove ${dict.title}?") },
            text = { Text("You can import it again later.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        withContext(Dispatchers.IO) { app.dictionaryDatabase.delete(dict.id) }
                        refresh()
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
    importError?.let { message ->
        AlertDialog(
            onDismissRequest = { importError = null },
            title = { Text("Import failed") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { importError = null }) { Text("OK") } },
        )
    }
}

/** A dictionary that can be downloaded: its size and a button, or how the download's getting on. */
@Composable
private fun CatalogRow(entry: DictionaryCatalog.Entry, state: CatalogDictionaries.Install?, onDownload: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.name, style = MaterialTheme.typography.titleSmall)
            Text(entry.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val status = when (state) {
                null, CatalogDictionaries.Install.Done -> "${entry.megabytes} MB, from its maker"
                CatalogDictionaries.Install.Queued -> "Waiting its turn…"
                is CatalogDictionaries.Install.Downloading -> "Downloading… ${(state.fraction * 100).toInt()}%"
                is CatalogDictionaries.Install.Importing -> "Setting up… ${"%,d".format(state.terms)} terms"
                is CatalogDictionaries.Install.Failed -> "Couldn't download"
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
        if (!CatalogDictionaries.underWay(state)) {
            TextButton(onClick = onDownload) {
                Text(if (state is CatalogDictionaries.Install.Failed) "Try again" else "Download")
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
                    if (dict.termCount > 0) append("${"%,d".format(dict.termCount)} terms")
                    if (dict.metaCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${"%,d".format(dict.metaCount)} frequency/pitch")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = dict.enabled, onCheckedChange = onEnabled)
        TextButton(onClick = onRemove) { Text("Remove") }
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
            title = "Shoulder triggers change lines",
            description = "RedMagic's triggers: left for the previous line, right for the next. The phone only " +
                "powers them in Game Space, so the app switches them on itself through Shizuku.",
        ) {
            Switch(checked = enabled, onCheckedChange = { enabled = it; app.prefs.shoulderTriggers = it })
        }
        if (!enabled) return@Column

        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (status) {
                ShoulderTriggers.Status.NotInstalled -> {
                    Text("Shizuku isn't installed.", color = MaterialTheme.colorScheme.secondary)
                    Text(
                        "Shizuku is a free app that grants adb-level access. Install it, open it and follow its " +
                            "wireless-debugging steps, then come back. Everything else works without it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ShoulderTriggers.Status.NotRunning -> {
                    Text("Shizuku isn't running.", color = MaterialTheme.colorScheme.secondary)
                    Text(
                        "It stops whenever the phone restarts, so start it again after a reboot. This app's " +
                            "permission is remembered.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = {
                        context.packageManager.getLaunchIntentForPackage(ShoulderTriggers.SHIZUKU_PACKAGE)
                            ?.let(context::startActivity)
                    }) { Text("Open Shizuku") }
                }
                ShoulderTriggers.Status.NeedsPermission -> {
                    Text("Shizuku is running; allow this app to use it.", color = MaterialTheme.colorScheme.secondary)
                    OutlinedButton(onClick = {
                        ShoulderTriggers.requestPermission { granted ->
                            if (granted) status = ShoulderTriggers.Status.Ready
                        }
                    }) { Text("Grant access") }
                }
                ShoulderTriggers.Status.Ready -> {
                    Text(
                        "Ready. The triggers work while a video is open, and switch off when you leave it.",
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = {
                            testing = !testing
                            ShoulderTriggers.testMode = testing
                            if (testing) ShoulderTriggers.start(context) else ShoulderTriggers.stop()
                        }) { Text(if (testing) "Stop test" else "Test triggers") }
                        if (testing) {
                            Text(
                                when {
                                    lastPress != null -> "Pressed: $lastPress"
                                    running -> "Press a trigger…"
                                    else -> "Starting…"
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
