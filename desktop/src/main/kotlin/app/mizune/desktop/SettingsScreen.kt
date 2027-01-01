package app.mizune.desktop

import app.mizune.ui.languageLabel
import app.mizune.ui.label
import app.mizune.ui.tr
import app.mizune.ui.InterfaceLanguage
import app.mizune.servers.ServerStatus
import app.mizune.servers.ServerAccount
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import app.mizune.ui.EditSubtitleTagsDialog
import app.mizune.ui.AddSubtitleSourceDialog
import app.mizune.ui.RemoveSubtitleSourceDialog
import app.mizune.ui.SUBTITLE_SOURCES_NOTE
import app.mizune.ui.SubtitleSources
import app.mizune.ui.SwitchIndicator
import app.mizune.subs.sources.SubtitleSource
import app.mizune.ui.Scrollbar
import app.mizune.ui.FrequencyIcon
import app.mizune.ui.FrequencyPalette
import app.mizune.ui.MediaServers
import app.mizune.ui.comprehensionTargets
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.anki.AnkiConnect
import app.mizune.anki.CardFormats
import app.mizune.anki.CardSource
import app.mizune.anki.MizuneNoteType
import app.mizune.anki.ankiConnectUri
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryInfo
import app.mizune.subs.SubtitleFiles
import app.mizune.ui.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import app.mizune.ui.SectionLabel
import app.mizune.ui.ServerMark
import app.mizune.ui.serverDetail
import app.mizune.ui.warningInk

/** The panes of the settings screen, in the order they appear in its sidebar. */
enum class SettingsPane(private val title: String) {
    General("General"),
    Dictionaries("Dictionaries"),
    Playback("Playback"),
    Appearance("Appearance"),
    Anki("Anki"),
    Keyboard("Keyboard"),
    /** Opened from the app's name at the foot of the sidebar, not listed with the rest. */
    About("About");

    val label: String get() = tr(title)
}

private val SidebarWidth = 216.dp
private val ContentWidth = 620.dp

/**
 * The settings screen: the sidebar, the open pane, and beside it, while the window has room, a
 * preview of what the pane's settings do (SettingsPreview.kt).
 */
@Composable
fun SettingsChrome(
    app: DesktopApp,
    pane: SettingsPane,
    onPane: (SettingsPane) -> Unit,
    onBack: () -> Unit,
    onRestartToUpdate: () -> Unit = {},
    closing: Boolean = false,
) {
    val facts = remember { PaneFacts() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val beside = maxWidth >= PreviewWindowWidth && hasPreview(pane)
        // the settings keep to their own width, and the preview takes the rest
        val previewWidth = maxOf(PreviewMinWidth, maxWidth - SidebarWidth - PaneWithPreview)
        Chrome(
            header = { InterfaceLayout { SettingsHeader(pane) } },
            body = {
                InterfaceLayout {
                    SettingsBody(app, pane, onRestartToUpdate, facts, previewBeside = beside, onAnki = { onPane(SettingsPane.Anki) })
                }
            },
            leading = { InterfaceLayout { SettingsSidebar(app, pane, onPane = onPane, onBack = onBack) } },
            trailing = if (beside) {
                { InterfaceLayout { SettingsPreview(app, pane, facts, Modifier.width(previewWidth), closing) } }
            } else null,
        )
    }
}

/** What a pane has found out that its preview shows too, so the two don't ask twice. */
class PaneFacts {
    /** The dictionaries, in their order, once the Dictionaries pane has read them. */
    var dictionaries by mutableStateOf<List<DictionaryInfo>?>(null)
    /** Whether AnkiConnect answered: null while it's being asked, or while cards are off. */
    var ankiConnected by mutableStateOf<Boolean?>(null)
    /** The chosen note type's fields, once AnkiConnect has said what they are. */
    var ankiFields by mutableStateOf<List<String>>(emptyList())
    /** The Keyboard pane's row the pointer is on (its action), for the preview to light its keys. */
    var pointedRow by mutableStateOf<String?>(null)
    /** The rows the preview's pointed-at key does, for the pane to pick out. */
    var litRows by mutableStateOf<Set<String>>(emptySet())
    /** The part of the pane the pointer last went into, kept once it's left, for a preview that shows either of two things. */
    var pointedSection by mutableStateOf<String?>(null)
}

/** Between a pane's sections. */
private val SectionGap = 26.dp

/** Tells the preview the pointer's gone into this part of the pane: [section], or null for the pane's main part. */
@Composable
private fun Modifier.pointedAs(section: String?): Modifier {
    val facts = LocalPaneFacts.current
    return pointerInput(section) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) facts.pointedSection = section
            }
        }
    }
}

internal val LocalPaneFacts = staticCompositionLocalOf { PaneFacts() }

/** The window as wide as this, or wider, has the preview beside the settings. */
internal val PreviewWindowWidth = 1180.dp
private val PreviewMinWidth = 360.dp
/** The open pane's width while the preview's beside it: its own, and the preview takes the rest. */
private val PaneWithPreview = ContentWidth

/** Header content for the settings screen: the open pane's name, over the content it titles. */
@Composable
fun SettingsHeader(pane: SettingsPane) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Text(pane.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * The sidebar: the way out of settings on the title-bar line (the traffic lights sit to its
 * left), the panes, and the version at the foot.
 */
@Composable
fun SettingsSidebar(
    app: DesktopApp,
    pane: SettingsPane,
    onPane: (SettingsPane) -> Unit,
    onBack: () -> Unit,
) {
    val update by app.updater.state.collectAsState()
    Row(Modifier.width(SidebarWidth).fillMaxHeight()) {
        Column(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth().height(HeaderHeight).movesWindow().absolutePadding(right = 10.dp)) {
                // clear of the traffic lights on macOS
                Text(
                    tr("Settings"),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.align(AbsoluteAlignment.CenterLeft).absolutePadding(left = HeaderStart),
                )
                TextAction(
                    "‹",
                    onClick = onBack,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.align(AbsoluteAlignment.CenterRight),
                )
            }
            Column(Modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SettingsPane.entries.filter { it != SettingsPane.About }.forEach { entry ->
                    NavItem(entry.label, selected = entry == pane, onClick = { onPane(entry) })
                }
            }
            Spacer(Modifier.weight(1f))
            HorizontalDivider(color = MaterialTheme.colorScheme.hairline)
            // the app's name and version open About, lit like a selected pane while it's open
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val about = pane == SettingsPane.About
            Row(
                Modifier.fillMaxWidth().padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        when {
                            about -> MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
                            hovered -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                            else -> Color.Transparent
                        },
                    )
                    .hoverable(interaction)
                    .clickable(interaction, indication = null) { onPane(SettingsPane.About) }
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // the app icon carries its own margin, so 40 dp draws a 32 dp tile
                AppIcon(40.dp)
                Column(Modifier.weight(1f)) {
                    Text("Mizune", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        tr("Version {0}", APP_VERSION) + if (update == UpdateState.UpToDate) tr(" · latest") else "",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    UpdateLine(update)
                }
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.hairline)
    }
}

/**
 * Under the version at the foot of the sidebar: an update that's out, on its way (with a bar that
 * fills as it downloads) or ready. Its notes and the way to get it or install it are in About.
 */
@Composable
private fun UpdateLine(update: UpdateState) {
    val text = when (update) {
        is UpdateState.Waiting -> tr("{0} waits for an unmetered connection", update.version)
        is UpdateState.Downloading -> tr("{0} on its way · {1}%", update.version, (update.progress * 100).toInt())
        is UpdateState.Ready -> tr("{0} is ready to install", update.version)
        is UpdateState.Offered -> tr("{0} is out", update.version)
        is UpdateState.Available -> tr("{0} is out", update.version)
        else -> return
    }
    val lit = update is UpdateState.Ready || update is UpdateState.Offered || update is UpdateState.Available
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = if (lit) FontWeight.Medium else null,
        color = if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (update is UpdateState.Downloading) {
        val filled by animateFloatAsState(update.progress, label = "filled")
        Box(
            Modifier.padding(top = 5.dp, bottom = 2.dp).fillMaxWidth().height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        ) {
            Box(Modifier.fillMaxWidth(filled).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        }
    }
}

/** The open pane: its settings as cards of rows, a section heading above each card. */
@Composable
fun SettingsBody(
    app: DesktopApp,
    pane: SettingsPane,
    onRestartToUpdate: () -> Unit = {},
    facts: PaneFacts = remember { PaneFacts() },
    /** Whether the preview's beside the pane, which then shows what the pane would itself. */
    previewBeside: Boolean = false,
    onAnki: (() -> Unit)? = null,
) = CompositionLocalProvider(LocalPaneFacts provides facts, LocalPreviewBeside provides previewBeside) {
    val scroll = androidx.compose.runtime.key(pane) { rememberScrollState() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Column(
                Modifier.widthIn(max = ContentWidth).padding(start = 32.dp, end = 32.dp, top = 24.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(SectionGap),
            ) {
                if (pane != SettingsPane.Anki && onAnki != null) {
                    LocalAnkiWarning.current?.let { AnkiBanner(it, onAnki) }
                }
                when (pane) {
                    SettingsPane.General -> GeneralPane(app)
                    SettingsPane.Dictionaries -> DictionariesPane(app)
                    SettingsPane.Playback -> PlaybackPane(app)
                    SettingsPane.Appearance -> AppearancePane(app)
                    SettingsPane.Anki -> AnkiPane(app)
                    SettingsPane.Keyboard -> KeyboardPane(app.settings)
                    SettingsPane.About -> AboutPane(app, onRestartToUpdate)
                }
            }
        }
        Scrollbar(scroll)
    }
}

private val LocalPreviewBeside = staticCompositionLocalOf { false }

@Composable
private fun NavItem(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scheme = MaterialTheme.colorScheme
    Text(
        label,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        color = if (selected) scheme.primary else scheme.onSurface.copy(alpha = 0.78f),
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    selected -> scheme.primary.copy(alpha = 0.13f)
                    hovered -> scheme.onSurface.copy(alpha = 0.05f)
                    else -> Color.Transparent
                },
            )
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

// --- panes ----------------------------------------------------------------------------------

@Composable
private fun GeneralPane(app: DesktopApp) {
    val settings = app.settings
    var removingFolder by remember { mutableStateOf(false) }
    Section(tr("Library")) {
        Card {
            SettingRow(
                title = tr("Media folder"),
                detail = settings.libraryRoot ?: tr("No folder chosen"),
                detailMono = settings.libraryRoot != null,
            ) {
                SmallButton(if (settings.libraryRoot == null) tr("Choose…") else tr("Change…")) {
                    chooseFolder(settings.libraryRoot?.let(::File))?.let { settings.updateLibraryRoot(it.path) }
                }
                if (settings.libraryRoot != null) SmallButton(tr("Remove…")) { removingFolder = true }
            }
        }
    }
    if (removingFolder) {
        RemoveFolderDialog(onDismiss = { removingFolder = false }) {
            removingFolder = false
            settings.removeLibraryRoot()
        }
    }
    MediaServersSection(app.servers)
    Section(tr("Languages")) {
        Card {
            SettingRow(tr("Interface language")) {
                InterfaceLanguageSelect(settings)
            }
            RowDivider()
            SettingRow(tr("Study language")) {
                LanguageSelect(settings.targetLanguage, allowNone = false) {
                    it?.let(settings::updateTargetLanguage)
                }
            }
            RowDivider()
            val peekKey = settings.keyMap.label(PlayerAction.Peek)
            SettingRow(
                tr("Peek language"),
                detail = peekKey?.let { tr("Hold {0} to show subtitles in this language", it) } ?: tr("Hold the line to show subtitles in this language"),
                detailKey = peekKey,
                note = settings.peekLanguage?.let(::peekLanguageNote),
            ) {
                LanguageSelect(settings.peekLanguage, allowNone = true, onSelect = settings::updatePeekLanguage)
            }
        }
    }
    PictureModels(app)
    Section(tr("Browser")) {
        Card {
            BrowserExtensionRow(settings)
        }
    }
    Section(tr("Updates")) {
        Card {
            if (app.updater.updatesItself) {
                ToggleRow(
                    tr("Update automatically"),
                    tr("Downloads new versions in the background, over connections that aren't metered, and puts them in when you quit"),
                    settings.autoUpdate,
                ) {
                    settings.updateAutoUpdate(it)
                    app.updater.checkNow()
                }
                RowDivider()
            }
            ToggleRow(
                tr("Show updates in the header"),
                tr("A new version shows at the top of the library, as well as here"),
                settings.updatesInHeader, settings::updateUpdatesInHeader,
            )
        }
    }
    Section(tr("Privacy")) {
        Card {
            ToggleRow(
                tr("Send anonymous usage counts"),
                USAGE_STATS_DETAIL,
                settings.usageStats, settings::updateUsageStats,
            )
        }
    }
}

/** The media servers signed in to, and the way to add one. */
@Composable
internal fun MediaServersSection(servers: MediaServers) {
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<ServerAccount?>(null) }
    Section(tr("Media servers")) {
        Card {
            if (servers.accounts.isEmpty()) {
                SettingRow(tr("No media servers"), tr("Jellyfin is added by its address, and Plex with your Plex account."))
            }
            servers.accounts.forEachIndexed { i, account ->
                if (i > 0) RowDivider()
                val status = servers.status(account)
                val fine = status == null || status == ServerStatus.Ok
                Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    ServerMark(MaterialTheme.colorScheme.control, MaterialTheme.colorScheme.controlLine, account.kind, connected = fine)
                    Box(Modifier.weight(1f)) {
                        SettingRow(
                            account.name,
                            detail = serverDetail(account, status),
                            detailColor = if (fine) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.warningInk,
                        ) {
                            if (status == ServerStatus.SignedOut) {
                                SmallButton(tr("Sign in…")) { servers.openSignIn(account) }
                            } else {
                                SmallButton(tr("Sign out")) { scope.launch(Dispatchers.IO) { servers.signOut(account) } }
                            }
                            SmallButton(tr("Remove…")) { removing = account }
                        }
                    }
                }
            }
            // the footer strip that adds one, as Dictionaries has
            Row(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                TextAction(
                    tr("+ Add a server…"),
                    onClick = { servers.openSignIn() },
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (servers.accounts.isNotEmpty()) {
            Text(
                tr("To list a server's shows among your own folders rather than in their own group, choose Mixed in from the server's icon at the top of the library."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, top = 8.dp),
            )
        }
        if (servers.keptInFile) {
            Text(
                tr("Your server sign-in is kept in a file in Mizune's data folder, as there's no system keyring to hold it."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, top = 8.dp),
            )
        }
    }
    removing?.let { account ->
        RemoveServerDialog(account, serverDetail(account, servers.status(account)), onDismiss = { removing = null }) {
            removing = null
            scope.launch(Dispatchers.IO) { servers.remove(account) }
        }
    }
}

/** The subtitle sources added, and the way to add one. */
@Composable
private fun SubtitleSourcesSection(sources: SubtitleSources) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SubtitleSource?>(null) }
    var tagging by remember { mutableStateOf<SubtitleSource?>(null) }
    LaunchedEffect(sources.sources.map { it.id }) { withContext(Dispatchers.IO) { sources.check() } }
    Section(tr("Subtitle sources")) {
        Card {
            if (sources.sources.isEmpty()) {
                SettingRow(tr("No subtitle sources"), tr("Add a site you have an account on to look for subtitles there."))
            }
            sources.sources.forEachIndexed { i, source ->
                if (i > 0) RowDivider()
                val problem = sources.problem(source)
                SettingRow(
                    source.name,
                    detail = problem ?: source.address,
                    note = source.tags.joinToString(" · ").ifBlank { null },
                    detailMono = problem == null,
                    detailColor = if (problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.warningInk,
                ) {
                    SmallButton(tr("Tags…")) { tagging = source }
                    SmallButton(tr("Remove…")) { removing = source }
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                TextAction(
                    tr("+ Add a source…"),
                    onClick = { adding = true },
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text(
            SUBTITLE_SOURCES_NOTE + tr(" To choose a subtitle file yourself, whatever its name, use Add subtitles in the player's menu."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp, top = 8.dp),
        )
        if (sources.keptInFile && sources.sources.isNotEmpty()) {
            Text(
                tr("Your tokens are kept in a file in Mizune's data folder, as there's no system keyring to hold them."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, top = 8.dp),
            )
        }
    }
    tagging?.let { EditSubtitleTagsDialog(sources, it, DesktopSignInViews) { tagging = null } }
    if (adding) AddSubtitleSourceDialog(sources, DesktopSignInViews) { adding = false }
    removing?.let { source ->
        RemoveSubtitleSourceDialog(source, DesktopSignInViews, onDismiss = { removing = null }) {
            removing = null
            scope.launch(Dispatchers.IO) { sources.remove(source) }
        }
    }
}

/** Lets the browser extension start Mizune, and says which browsers know about it. */
@Composable
private fun BrowserExtensionRow(settings: Settings) {
    val registration = remember { BrowserRegistration() }
    val scope = rememberCoroutineScope()
    var browsers by remember { mutableStateOf<List<String>?>(null) }
    // registering again each time is cheap, and catches a browser installed since
    LaunchedEffect(settings.browserExtension) {
        browsers = if (settings.browserExtension) withContext(Dispatchers.IO) { registration.register() } else null
    }
    fun change(on: Boolean) {
        settings.updateBrowserExtension(on)
        if (!on) scope.launch(Dispatchers.IO) { registration.unregister() }
    }
    val note = when {
        !registration.available -> tr("Only the installed app can be started by a browser")
        settings.browserExtension && browsers?.isNotEmpty() == true -> tr("Set up for {0}", browsers!!.joinToString(", "))
        else -> null
    }
    Box(Modifier.clickable(enabled = registration.available) { change(!settings.browserExtension) }) {
        SettingRow(
            tr("Browser extension"),
            tr("Lets Mizune's extension for Chrome and Firefox look words up and add cards on Netflix, YouTube and other sites. Mizune doesn't need to be open."),
            note = note,
        ) { Toggle(settings.browserExtension && registration.available) { if (registration.available) change(it) } }
    }
}

/** Said wherever a peek language is picked: the subtitles are the user's own, and which can't be read. */
fun peekLanguageNote(code: String): String {
    val name = languageLabel(code)
    val files = tr("To peek in {0}, use a subtitle track in the video or add a subtitle file. Mizune doesn’t translate subtitles.", name)
    return if (!OcrModel.supports(code)) files + " " + tr("Picture subtitles in {0} cannot be read.", name) else files
}

/** What the usage counts are, wherever they can be turned off. */
val USAGE_STATS_DETAIL: String get() =
    tr("Once a day: a random id for this install, your system and the app's version. Nothing you watch or look up.")


@Composable
private fun DictionariesPane(app: DesktopApp) {
    val scope = rememberCoroutineScope()
    var dictionaries by remember { mutableStateOf<List<DictionaryInfo>>(emptyList()) }
    var importing by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    val facts = LocalPaneFacts.current
    LaunchedEffect(app.dictionaryChanges) {
        dictionaries = withContext(Dispatchers.IO) { app.database.dictionaries() }
        facts.dictionaries = dictionaries
    }
    fun change(action: () -> Unit) = scope.launch {
        withContext(Dispatchers.IO) { action() }
        app.dictionaryChanges++
    }

    Section(
        tr("Installed dictionaries"),
        note = tr("Simple lookup and Anki use the first dictionary with a definition. Turn off English dictionaries to hide English definitions."),
    ) {
        Card {
            dictionaries.forEachIndexed { index, dictionary ->
                if (index > 0) RowDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column {
                        Arrow("▲", enabled = index > 0) { change { app.database.move(dictionary.id, -1) } }
                        Arrow("▼", enabled = index < dictionaries.lastIndex) { change { app.database.move(dictionary.id, 1) } }
                    }
                    Column(Modifier.weight(1f)) {
                        val edition = DictionaryCatalog.jmdict(dictionary.title)
                        Text(edition?.label() ?: dictionary.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            "${count(dictionary.termCount)} " +
                                (if (dictionary.termCount == 1) tr("term") else tr("terms")) +
                                if (dictionary.metaCount > 0) " · ${count(dictionary.metaCount)} " + tr("frequency/pitch") else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Toggle(dictionary.enabled) { on -> change { app.database.setEnabled(dictionary.id, on) } }
                    TextAction(
                        tr("Remove"),
                        onClick = { change { app.database.delete(dictionary.id) } },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            // the footer strip that adds one
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextAction(
                    tr("+ Import Yomitan dictionary…"),
                    enabled = importing == null,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                    onClick = {
                        val file = chooseDictionaryZip() ?: return@TextAction
                        importError = null
                        importing = tr("Importing {0}…", file.name)
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    app.importDictionary(file) { progress ->
                                        importing = tr("Importing {0}… {1} terms", file.name, count(progress.terms))
                                    }
                                }
                            }
                            importing = null
                            result.onFailure {
                                app.logError("import ${file.name}", it)
                                importError = it.message ?: it.toString()
                            }
                        }
                    },
                )
                importing?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        importError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 2.dp, top = 8.dp))
        }
    }

    Section(
        tr("More dictionaries"),
        note = tr("Downloaded from the people who make them"),
    ) {
        Card { DictionaryDownloads(app, dictionaries, setup = false) }
    }
}

@Composable
private fun PlaybackPane(app: DesktopApp) {
    val settings = app.settings
    Section(tr("Playback")) {
        Card {
            ToggleRow(
                tr("Stop at the end of each line"),
                tr("Pauses after every subtitle so you can read it"),
                settings.autoPause, settings::updateAutoPause,
            )
            RowDivider()
            ToggleRow(tr("Pause when you look up a word"), null, settings.pauseOnLookup, settings::updatePauseOnLookup)
            RowDivider()
            ToggleRow(
                tr("Simple lookup"),
                tr("Shorter entries, and the panel shows the lines around the one playing"),
                settings.simpleLookup, settings::updateSimpleLookup,
            )
            RowDivider()
            ToggleRow(tr("Copy each line to the clipboard"), null, settings.copyLines, settings::updateCopyLines)
        }
    }
    Section(tr("Subtitle words")) {
        Card {
            ToggleRow(
                tr("Colour words by frequency"),
                tr("Automatic lookup favours the most common words. Words without a rank keep their usual colour."),
                settings.frequencyColours, settings::updateFrequencyColours,
            )
            if (settings.frequencyColours) {
                val palette = settings.frequencyPalette
                fun rank(n: Int) = "${n / 1000},000"
                listOf(tr("Most common"), tr("Common"), tr("Less common"), tr("Rare")).forEachIndexed { i, name ->
                    RowDivider()
                    SettingRow(name) {
                        if (i < palette.thresholds.size) {
                            val options = FrequencyPalette.choices[i]
                            Select(tr("Up to {0}", rank(palette.thresholds[i])), options.map { tr("Up to {0}", rank(it)) },
                                { settings.updateThreshold(i, options[it]) }, width = 118.dp)
                        } else {
                            Text(tr("Above {0}", rank(palette.thresholds.last())), style = MaterialTheme.typography.bodySmall)
                        }
                        WordColour(name, palette, i) { settings.updateWordColour(i, it) }
                    }
                }
            }
            RowDivider()
            ToggleRow(
                tr("Highlight words with Anki"),
                if (settings.ankiEnabled) tr("Known words appear dimmer. Automatic lookup prioritises words you’re still learning.")
                else tr("Turn on Anki in Settings to check your decks."),
                settings.highlightWithAnki, settings::updateHighlightWithAnki,
            )
            RowDivider()
            ToggleRow(
                tr("Show known word percentage"),
                if (settings.ankiEnabled) tr("Mizune reads Japanese subtitles for visible videos and saves a local copy of your Anki words for offline use.")
                else tr("Turn on Anki in Settings to check your decks."),
                settings.showComprehension, settings::updateShowComprehension,
            )
            if (settings.showComprehension && settings.ankiEnabled) {
                NestedDivider()
                Box(Modifier.padding(start = NESTED_INSET)) {
                    SettingRow(tr("Target percentage"), tr("Badge colours show how each video compares with this percentage of known words.")) {
                        Select(
                            "${settings.comprehensionTarget}%", comprehensionTargets.map { "$it%" },
                            { settings.updateComprehensionTarget(comprehensionTargets[it]) }, width = 90.dp,
                        )
                    }
                }
            }
            if ((settings.highlightWithAnki || settings.showComprehension) && settings.ankiEnabled) {
                NestedDivider()
                SubtitleDeckRow(settings)
                NestedDivider()
                NestedToggleRow(
                    tr("Mature cards only"),
                    tr("A word counts as known if at least one card in the selected decks has a review interval of 21 days or more."),
                    settings.matureOnly, settings::updateMatureOnly,
                )
            }
        }
    }
    SubtitleSourcesSection(app.subtitleSources)
}

@Composable
internal fun SubtitleDeckRow(settings: Settings, inset: Dp = NESTED_INSET) {
    val url = settings.ankiUrl
    var refresh by remember { mutableIntStateOf(0) }
    var decks by remember(url, refresh) { mutableStateOf<Result<List<String>>?>(null) }
    LaunchedEffect(url, refresh) {
        decks = withContext(Dispatchers.IO) { runCatching { AnkiConnect(url).decks() } }
    }
    val detail = when {
        decks == null -> tr("Loading decks from Anki…")
        decks?.isFailure == true -> tr("Mizune could not load your decks. Check that Anki is open.")
        settings.decksToCheck.isEmpty() -> tr("Choose at least one deck to check subtitle words.")
        else -> tr("Mizune includes subdecks. New cards still go to the deck set in Anki settings.")
    }
    Box(Modifier.padding(start = inset)) {
        SettingRow(tr("Decks to check"), detail) {
            if (decks?.isFailure == true || settings.showComprehension) {
                SmallButton(if (decks?.isFailure == true) tr("Retry") else tr("Refresh")) {
                    refresh++
                    settings.refreshDeckWords()
                }
            }
            decks?.getOrNull()?.let { SubtitleDeckPicker(settings, it) }
        }
    }
}

@Composable
private fun SubtitleDeckPicker(settings: Settings, available: List<String>) {
    var open by remember { mutableStateOf(false) }
    val checked = settings.decksToCheck
    val follow = settings.subtitleDecks == null
    val label = when {
        follow -> tr("Follow card deck")
        checked.isEmpty() -> tr("No decks")
        else -> checked.joinToString(", ")
    }
    val scheme = MaterialTheme.colorScheme
    Box {
        Row(
            Modifier.width(220.dp).clip(RoundedCornerShape(8.dp)).background(scheme.control)
                .border(1.dp, scheme.controlLine, RoundedCornerShape(8.dp))
                .clickable { open = true }.pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = tr("Decks to check") }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("▾", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            DropdownMenuItem(
                text = { Text(tr("Follow card deck")) },
                leadingIcon = { Checkbox(checked = follow, onCheckedChange = null) },
                onClick = { settings.updateSubtitleDecks(null); open = false },
            )
            if (available.isNotEmpty()) DropdownMenuItem(
                text = { Text(tr("Select all decks")) },
                onClick = { settings.updateSubtitleDecks(available.toSet()) },
            )
            RowDivider()
            for (deck in (available + checked).distinct()) {
                DropdownMenuItem(
                    text = { Text(deck) },
                    leadingIcon = { Checkbox(checked = deck in checked, onCheckedChange = null) },
                    onClick = { settings.updateSubtitleDecks(if (deck in checked) checked - deck else checked + deck) },
                )
            }
        }
    }
}

@Composable
private fun WordColour(name: String, palette: FrequencyPalette, index: Int, onChange: (Int?) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val colour = palette.colour(index, dark, scheme.onSurface)
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(scheme.control)
                .border(1.dp, scheme.controlLine, RoundedCornerShape(8.dp))
                .clickable { open = true }.pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = tr("{0} word colour", name) }
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FrequencyIcon(index, colour)
            Text("▾", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val presets = if (dark) FrequencyPalette.darkColours + listOf(0xFFD49A, 0xFFADBF, 0xFFFFFF)
                else FrequencyPalette.lightColours + listOf(0x8C5008, 0xAA3157, 0x161616)
            val labels = listOf(tr("Lavender"), tr("Blue"), tr("Jade"), tr("Amber"), tr("Rose"), if (dark) tr("White") else tr("Black"))
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEachIndexed { i, rgb ->
                    Box(Modifier.size(24.dp).clip(CircleShape).background(Color(rgb or 0xFF000000.toInt()))
                        .clickable { onChange(rgb); open = false }.pointerHoverIcon(PointerIcon.Hand)
                        .semantics { contentDescription = labels[i] })
                }
            }
            var hex by remember(open, colour) { mutableStateOf("#%06X".format(colour.toArgb() and 0xFFFFFF)) }
            val rgb = hex.removePrefix("#").takeIf { it.length == 6 && it.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' } }?.toIntOrNull(16)
            Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextInput(hex, { hex = it.trim() }, width = 108.dp, placeholder = "#RRGGBB")
                TextAction(tr("Apply"), { onChange(rgb); open = false }, enabled = rgb != null)
            }
            DropdownMenuItem(text = { Text(tr("Use theme default")) }, onClick = { onChange(null); open = false })
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AppearancePane(app: DesktopApp) {
    val settings = app.settings
    val facts = LocalPaneFacts.current
    Section(tr("Theme")) {
        Card {
            ThemePicker(settings, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp))
            RowDivider()
            SettingRow(tr("App icon"), if (isMac) tr("In the Dock while Mizune is open") else tr("On the taskbar while Mizune is open")) {
                Select(
                    text = settings.appIcon.label.let { tr(it) },
                    options = AppIcon.entries.map { tr(it.label) },
                    onSelect = { settings.updateAppIcon(AppIcon.entries[it]) },
                )
            }
            RowDivider()
            ToggleRow(tr("Show scrollbars"), tr("Shows a scrollbar beside lists and pages that scroll"), settings.scrollbars, settings::updateScrollbars)
        }
    }
    // the library's look; pointing here, the preview shows the library rather than the player
    Box(Modifier.pointedAs("Library")) {
        Section(tr("Library")) {
            Card {
                ToggleRow(
                    tr("Large pictures"),
                    tr("Shows what you're watching big, across the top of the library and of each show"),
                    settings.largePictures, settings::updateLargePictures,
                )
                RowDivider()
                ToggleRow(
                    tr("Continue watching"),
                    tr("Shows the videos you stopped partway at the top of the library"),
                    settings.continueWatching, settings::updateContinueWatching,
                )
                RowDivider()
                ToggleRow(
                    tr("Show progress"),
                    tr("Shows what you've watched in the library"),
                    settings.showProgress, settings::updateShowProgress,
                )
                // what it shows, set in from it, while it's on
                if (settings.showProgress) {
                    NestedDivider()
                    NestedToggleRow(
                        tr("Checkmarks"),
                        tr("On watched videos, and on folders once every video in them is watched"),
                        settings.progressChecks, settings::updateProgressChecks,
                    )
                    NestedDivider()
                    NestedToggleRow(
                        tr("Video progress"),
                        tr("A line along the foot of a video's picture, as far as you've got"),
                        settings.videoProgress, settings::updateVideoProgress,
                    )
                    NestedDivider()
                    NestedToggleRow(
                        tr("Folder progress"),
                        tr("A slice for each video along the foot of a folder's picture"),
                        settings.folderProgress, settings::updateFolderProgress,
                    )
                }
                RowDivider()
                ToggleRow(
                    tr("Tidy up names"),
                    tr("Hides release tags like [Group] and 1080p, and shows episodes as Episode 1"),
                    settings.tidyNames, settings::updateTidyNames,
                )
                RowDivider()
                ToggleRow(
                    tr("Number the episodes"),
                    tr("Shows each video's place in its folder on its thumbnail"),
                    settings.episodeNumbers, settings::updateEpisodeNumbers,
                )
            }
        }
    }
    // the rest is the player's
    Column(Modifier.pointedAs(null), verticalArrangement = Arrangement.spacedBy(SectionGap)) {
        Section(tr("Video")) {
            Card {
                ToggleRow(
                    tr("Fill the video area"),
                    tr("Crops the edges instead of letterboxing"),
                    settings.videoFill, settings::updateVideoFill,
                )
                RowDivider()
                ToggleRow(tr("Rounded corners"), null, settings.roundedCorners, settings::updateRoundedCorners)
            }
        }
        Section(tr("Shaders")) {
            Card {
                val preset = settings.anime4kPreset
                SettingRow("Anime4K", presetDetail(preset)) {
                    Select(
                        text = preset.label,
                        options = Anime4K.Preset.entries.map { it.label },
                        onSelect = { settings.updateAnime4kPreset(Anime4K.Preset.entries[it]) },
                    )
                }
                RowDivider()
                // the modes start folded away
                var advanced by remember { mutableStateOf(false) }
                Box(Modifier.clickable { advanced = !advanced }.pointerHoverIcon(PointerIcon.Hand)) {
                    SettingRow(tr("Advanced")) {
                        Text(if (advanced) "▾" else "▸", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (advanced) {
                    RowDivider()
                    val mode = settings.anime4kMode
                    SettingRow(tr("Mode"), mode?.detail ?: tr("A, B or C, from each video's resolution")) {
                        Select(
                            text = mode?.label ?: tr("By video"),
                            options = listOf(tr("By video")) + Anime4K.Mode.entries.map { it.label },
                            onSelect = { settings.updateAnime4kMode(Anime4K.Mode.entries.getOrNull(it - 1)) },
                        )
                    }
                }
            }
        }
        Section(tr("Subtitles")) {
            Card {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(tr("Size"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(80.dp))
                    Text("A", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val scheme = MaterialTheme.colorScheme
                    val colors = SliderDefaults.colors(
                        activeTrackColor = scheme.primary,
                        inactiveTrackColor = scheme.onSurfaceVariant.copy(alpha = 0.25f),
                    )
                    Slider(
                        value = settings.subtitleSize,
                        onValueChange = settings::updateSubtitleSize,
                        valueRange = 18f..56f,
                        colors = colors,
                        // a plain bar and a round handle, not Material's tall pill and end dot
                        thumb = { Box(Modifier.size(15.dp).clip(CircleShape).background(scheme.primary)) },
                        track = { state ->
                            SliderDefaults.Track(
                                sliderState = state,
                                colors = colors,
                                drawStopIndicator = null,
                                thumbTrackGapSize = 0.dp,
                                modifier = Modifier.height(4.dp),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Text("A", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "${settings.subtitleSize.toInt()} pt",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(44.dp),
                    )
                }
                // the size as it will look over a video, rather than as a number, unless the preview's
                // beside the pane, showing it in the player
                if (!LocalPreviewBeside.current) Box(
                    Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp).fillMaxWidth().height(96.dp)
                        .clip(RoundedCornerShape(7.dp)).background(Color(0xFF16181C))
                        .border(1.dp, MaterialTheme.colorScheme.hairline, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Text(
                        "今日はいい天気ですね",
                        color = Color.White,
                        fontSize = settings.subtitleSize.sp,
                        lineHeight = (settings.subtitleSize * 1.2f).sp,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 14.dp),
                    )
                }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { facts.pointedSection = null } }
}

/** What AnkiConnect reported: the collection's note types and decks. */
internal class AnkiCollection(val noteTypes: List<String>, val decks: List<String>)

private fun presetDetail(preset: Anime4K.Preset): String = when (preset) {
    Anime4K.Preset.OFF -> tr("Sharpens and upscales anime on the GPU")
    Anime4K.Preset.AUTO -> tr("Using {0}", if (Anime4K.fast(preset, Anime4K.hardware)) tr("Fast") else tr("Best"))
    Anime4K.Preset.FAST -> tr("Lighter networks, which most GPUs keep up with")
    Anime4K.Preset.BEST -> tr("Anime4K's largest networks; needs a powerful GPU")
}

@Composable
private fun AnkiPane(app: DesktopApp) {
    val settings = app.settings
    // The address is saved once typing pauses. Until then the controls mustn't use the old collection.
    var typed by remember { mutableStateOf<String?>(null) }
    val url = typed?.trim() ?: settings.ankiUrl
    val valid = remember(url) { ankiConnectUri(url) != null }
    LaunchedEffect(typed) {
        if (typed == null || !valid) return@LaunchedEffect
        delay(600)
        settings.updateAnkiUrl(url)
    }

    val activeUrl = url.takeIf { settings.ankiEnabled && valid && it == settings.ankiUrl }
    var refresh by remember { mutableIntStateOf(0) }
    var collection by remember(activeUrl) { mutableStateOf<Result<AnkiCollection>?>(null) }
    val facts = LocalPaneFacts.current
    val warning = LocalAnkiWarning.current
    LaunchedEffect(activeUrl, valid, refresh, warning != null) {
        facts.ankiConnected = if (valid) null else false
        if (activeUrl == null) return@LaunchedEffect
        collection = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val anki = AnkiConnect(activeUrl)
                anki.version()
                // Mizune's own note type and deck, when they're the ones chosen and Anki hasn't got them
                runCatching { MizuneNoteType.ensure(anki, settings.ankiNoteType, settings.ankiDeck, tr("Show translation")) }
                AnkiCollection(anki.noteTypes(), anki.decks())
            }
        }
        collection = result
        facts.ankiConnected = result.isSuccess
    }

    // the chosen note type's fields, in Anki's order, with a mapping for every one of them
    var fields by remember { mutableStateOf<List<String>>(emptyList()) }
    val connected = collection?.getOrNull()
    LaunchedEffect(connected, settings.ankiNoteType) {
        fields = emptyList()
        val noteType = settings.ankiNoteType
        if (activeUrl == null || connected == null) return@LaunchedEffect
        val names = withContext(Dispatchers.IO) {
            runCatching { AnkiConnect(activeUrl).fieldNames(noteType) }.getOrNull()
        } ?: return@LaunchedEffect
        settings.fillCardFormat(noteType, names)
        fields = names
    }
    LaunchedEffect(fields) { facts.ankiFields = fields }

    Section(tr("Anki cards")) {
        Card {
            ToggleRow(
                tr("Make Anki cards"),
                tr("Press A in the player, or + on a word. Anki has to be open"),
                settings.ankiEnabled, settings::updateAnkiEnabled,
            )
            if (settings.ankiEnabled) {
                RowDivider()
                SettingRow(
                    "AnkiConnect",
                    detail = when {
                        !valid -> tr("Enter an HTTP or HTTPS address for AnkiConnect.")
                        collection == null -> tr("Connecting…")
                        connected != null -> tr("Connected")
                        warning != null -> warning.problem.message
                        else -> collection?.exceptionOrNull()?.message ?: tr("Couldn't connect")
                    },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(typed ?: settings.ankiUrl, { typed = it }, width = 190.dp, placeholder = AnkiConnect.DEFAULT_URL)
                        SmallButton(tr("Retry"), enabled = activeUrl != null) { refresh++ }
                    }
                }
            }
        }
        if (collection?.isFailure == true) {
            Text(
                tr("Cards are added through Anki, so it has to be open, with the AnkiConnect add-on (code 2055492159, under Tools › Add-ons › Get Add-ons)."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, top = 8.dp),
            )
        }
    }
    if (!settings.ankiEnabled || connected == null) return

    Section(tr("Cards")) {
        Card {
            SettingRow(tr("Note type")) {
                // Mizune's own is offered before it's in Anki; choosing it makes it there
                val noteTypes = (connected.noteTypes + MizuneNoteType.NAME).distinct()
                Select(
                    settings.ankiNoteType, noteTypes,
                    onSelect = {
                        settings.updateAnkiNoteType(noteTypes[it])
                        if (noteTypes[it] !in connected.noteTypes) refresh++
                    },
                    width = 220.dp,
                )
            }
            RowDivider()
            SettingRow(tr("Deck")) {
                val decks = (connected.decks + MizuneNoteType.DECK).distinct()
                Select(
                    settings.ankiDeck, decks,
                    onSelect = {
                        settings.updateAnkiDeck(decks[it])
                        if (decks[it] !in connected.decks) refresh++
                    },
                    width = 220.dp,
                )
            }
            RowDivider()
            SettingRow(tr("Tags"), tr("Separated by spaces")) {
                TextInput(settings.ankiTags, settings::updateAnkiTags, width = 220.dp)
            }
            RowDivider()
            ToggleRow(
                tr("Warn about duplicates"),
                tr("Ask before adding a card the deck already has. Off, it's added again"),
                settings.ankiWarnDuplicates, settings::updateAnkiWarnDuplicates,
            )
        }
        Text(
            tr("Mizune makes its own deck and note type in Anki for cards, unless you choose others. Japanese sentences, Lapis, JP Mining Note and Senren are known field by field too."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp, top = 8.dp),
        )
    }

    val noteType = settings.ankiNoteType
    val format = settings.ankiFormat
    if (format != null && fields.isNotEmpty()) {
        val preset = CardFormats.known(fields) != null
        Section(tr("Fields"), note = if (preset) tr("A known format: set up already") else tr("Guessed from the field names")) {
            Card {
                fields.forEachIndexed { index, field ->
                    if (index > 0) RowDivider()
                    val source = format.fields[field] ?: CardSource.None
                    SettingRow(field) {
                        Select(
                            tr(source.label), CardSource.entries.map { tr(it.label) },
                            onSelect = { settings.saveCardFormat(format.copy(fields = format.fields + (field to CardSource.entries[it]))) },
                            width = 240.dp, muted = source == CardSource.None,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    TextAction(
                        if (preset) tr("Reset to the {0} defaults", noteType) else tr("Reset to the suggested fields"),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall,
                        onClick = { settings.saveCardFormat(CardFormats.forNoteType(noteType, fields)) },
                    )
                }
            }
        }
    }

    Section(tr("Media")) {
        Card {
            SettingRow(tr("Audio around the line"), tr("Kept before and after it, so the first and last sounds aren't cut")) {
                val paddings = listOf(0.0, 0.15, 0.3, 0.5, 0.75)
                Select(
                    seconds(settings.ankiAudioPadding), paddings.map(::seconds),
                    onSelect = { settings.updateAnkiAudioPadding(paddings[it]) },
                    width = 100.dp,
                )
            }
            RowDivider()
            SettingRow(
                tr("Screenshot"),
                if (settings.ankiImageAnimated) tr("The whole line, moving, like a GIF") else tr("The frame on screen when you add the card"),
            ) {
                val kinds = listOf(tr("Animated"), tr("Still"))
                Select(
                    kinds[if (settings.ankiImageAnimated) 0 else 1], kinds,
                    onSelect = { settings.updateAnkiImageAnimated(it == 0) },
                    width = 100.dp,
                )
            }
            RowDivider()
            SettingRow(
                tr("Screenshot height"),
                if (settings.ankiImageAnimated) tr("AVIF: 15–60 KB a second at 360 px, by motion") else tr("AVIF: about 10 KB at 360 px"),
            ) {
                val heights = listOf(240, 360, 480, 720)
                Select(
                    "${settings.ankiImageHeight} px", heights.map { "$it px" },
                    onSelect = { settings.updateAnkiImageHeight(heights[it]) },
                    width = 100.dp,
                )
            }
        }
    }
}

private fun seconds(value: Double) = "%s s".format(value.toString().removeSuffix(".0"))

@Composable
private fun KeyboardPane(settings: Settings) {
    Section(tr("Tutorial")) {
        Card {
            SettingRow(
                tr("Player tutorial"),
                if (settings.playerTutorialSeen) tr("The short tour of the player shown the first time a video opens")
                else tr("Shows the next time a video opens"),
            ) {
                if (settings.playerTutorialSeen) SmallButton(tr("Show again")) { settings.updatePlayerTutorialSeen(false) }
            }
        }
    }
    Section(tr("In the player")) {
        PlayerKeyList(settings)
    }
    Section(tr("Always")) {
        Card {
            FIXED_KEYS.forEachIndexed { index, key ->
                if (index > 0) RowDivider()
                KeyRow(key.action, key.note) { key.caps.forEach { Keycap(it) } }
            }
        }
    }
}

/**
 * Every player action and its keys, to change: click a key to give it a new one (Esc cancels), its
 * × to take it off, + to add a second. A key another action had moves over, and the row says so.
 */
@Composable
internal fun PlayerKeyList(settings: Settings) {
    val map = settings.keyMap
    // the key being set (an action and which of its keys), and what to say in a row after a change
    var recording by remember { mutableStateOf<Pair<PlayerAction, Int>?>(null) }
    var said by remember { mutableStateOf<Pair<PlayerAction, String>?>(null) }
    var imported by remember { mutableStateOf<List<String>?>(null) }
    fun record(action: PlayerAction, slot: Int, pressed: KeyBinding) {
        recording = null
        val reason = pressed.fixed ?: tr("That key can't be used").takeUnless { KeyBinding.known(pressed.key) }
        if (reason != null) {
            said = action to reason
            return
        }
        val (next, from) = map.bind(action, slot, pressed)
        settings.updateKeyMap(next)
        said = from?.let { action to tr("{0} was {1}", pressed.label, it.label) }
    }
    Card {
        PlayerAction.entries.forEachIndexed { index, action ->
            if (index > 0) RowDivider()
            val note = said?.takeIf { it.first == action }?.second
            KeyRow(action.label, note ?: action.note, highlight = note != null) {
                val keys = map.keysFor(action)
                keys.forEachIndexed { slot, binding ->
                    KeyButton(
                        // one keycap a key, so ⇧← doesn't read as two
                        listOf(binding.label),
                        recording = recording == action to slot,
                        onClick = { recording = action to slot; said = null },
                        onRemove = { settings.updateKeyMap(map.unbind(action, slot)); said = null },
                        onKey = { record(action, slot, it) },
                        onCancel = { recording = null },
                    )
                }
                if (keys.size < KeyMap.MAX_KEYS) {
                    KeyButton(
                        null,
                        recording = recording == action to keys.size,
                        onClick = { recording = action to keys.size; said = null },
                        onRemove = null,
                        onKey = { record(action, keys.size, it) },
                        onCancel = { recording = null },
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallButton(tr("Export…")) {
            chooseKeyMapToSave()?.let { file -> runCatching { file.writeText(map.toJson()) } }
        }
        SmallButton(tr("Import…")) {
            chooseKeyMapToOpen()?.let { file ->
                val read = runCatching { KeyMap.fromJson(file.readText()) }
                    .getOrElse { KeyMap.Read(map, listOf(tr("Couldn't read {0}", file.name))) }
                settings.updateKeyMap(read.map)
                imported = read.problems
                said = null
            }
        }
        if (!map.isDefault) SmallButton(tr("Reset to defaults")) { settings.updateKeyMap(KeyMap.DEFAULT); said = null; imported = null }
    }
    imported?.let { problems ->
        Spacer(Modifier.height(8.dp))
        Text(
            if (problems.isEmpty()) tr("Imported.") else tr("Imported, except: ") + problems.joinToString("; ") + ".",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A row of the keyboard pane: what it does, a quieter [note], and its keys at the end. */
@Composable
private fun KeyRow(action: String, note: String?, highlight: Boolean = false, keys: @Composable () -> Unit) {
    val facts = LocalPaneFacts.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) {
        if (hovered) facts.pointedRow = action else if (facts.pointedRow == action) facts.pointedRow = null
    }
    val lit by animateColorAsState(
        if (action in facts.litRows) MaterialTheme.colorScheme.primary.copy(alpha = 0.09f) else Color.Transparent,
        tween(150), label = "lit",
    )
    Row(
        Modifier.fillMaxWidth().background(lit).hoverable(interaction).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(action, style = MaterialTheme.typography.bodyMedium)
            note?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { keys() }
    }
}

/**
 * One of an action's keys, as keycaps ([caps] null: the + for adding one). Clicked, it waits for a
 * key, taking it with whatever modifiers are held; Esc cancels. Hovered, an × on its corner removes it.
 */
@Composable
private fun KeyButton(
    caps: List<String>?,
    recording: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?,
    onKey: (KeyBinding) -> Unit,
    onCancel: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focus = remember { FocusRequester() }
    val scheme = MaterialTheme.colorScheme
    // whether it has had focus since it started waiting: requestFocus reports it unfocused on the
    // way, which isn't the user clicking elsewhere
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(recording) {
        focused = false
        if (recording) focus.requestFocus()
    }
    // the × sits over the key's corner, so the key and it are hovered as one
    Box(Modifier.hoverable(interaction)) {
        Row(
            Modifier
                .clip(RoundedCornerShape(7.dp))
                .border(1.dp, if (recording) scheme.primary else if (hovered) scheme.controlLine else Color.Transparent, RoundedCornerShape(7.dp))
                .focusRequester(focus)
                // clicking elsewhere stops it waiting; focus anywhere inside (the clickable's) counts
                .onFocusChanged { state ->
                    if (state.hasFocus) focused = true else if (recording && focused) onCancel()
                }
                .onPreviewKeyEvent { event ->
                    if (!recording) return@onPreviewKeyEvent false
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    when {
                        // a modifier on its own: wait for the key it goes with
                        event.key in MODIFIER_KEYS -> Unit
                        event.key == Key.Escape -> onCancel()
                        else -> onKey(KeyBinding(event.key, event.isShiftPressed, event.isCtrlPressed, event.isAltPressed, event.isMetaPressed))
                    }
                    true
                }
                .focusable()
                .clickable(interaction, indication = null, onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                recording -> Text(
                    tr("Press a key…"),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.primary,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
                caps == null -> Text(
                    "+",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant.copy(alpha = if (hovered) 1f else 0.5f),
                    modifier = Modifier.widthIn(min = 22.dp).padding(horizontal = 6.dp, vertical = 3.dp),
                    textAlign = TextAlign.Center,
                )
                else -> caps.forEach { Keycap(it) }
            }
        }
        if (hovered && !recording && caps != null && onRemove != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 6.dp, y = (-6).dp)
                    .size(15.dp)
                    .clip(CircleShape)
                    .background(scheme.onSurfaceVariant)
                    .clickable(onClick = onRemove)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .semantics { contentDescription = tr("Remove") },
                contentAlignment = Alignment.Center,
            ) {
                Text("×", fontSize = 11.sp, lineHeight = 11.sp, color = scheme.surface)
            }
        }
    }
}

private val MODIFIER_KEYS = setOf(
    Key.ShiftLeft, Key.ShiftRight, Key.CtrlLeft, Key.CtrlRight, Key.AltLeft, Key.AltRight,
    Key.MetaLeft, Key.MetaRight, Key.CapsLock, Key.Function,
)

/** A key that can't be changed, and what it does. */
internal class FixedKey(val caps: List<String>, val action: String, val note: String? = null)

internal val FIXED_KEYS get() = listOf(
    FixedKey(listOf("Esc"), tr("Close a lookup over the video, leave full screen, then back to the library")),
    FixedKey(listOf(if (isMac) "⌘" else "Ctrl", "1–6"), tr("Anime4K mode A, B, C, A+A, B+B, C+A"), if (isMac) tr("or Ctrl; turns it on") else tr("turns it on")),
    FixedKey(listOf(if (isMac) "⌘" else "Ctrl", "0"), tr("Anime4K off"), if (isMac) tr("or Ctrl") else null),
    FixedKey(emptyList(), tr("Look up a word"), tr("click or drag it; over the video, point at it")),
)

// --- pieces ---------------------------------------------------------------------------------

/** A card is a quiet surface, a step off the page in the theme's own tint. */
internal val ColorScheme.card: Color
    get() = surfaceVariant.copy(alpha = 0.7f).compositeOver(background)

/** The background of a control that takes input, a step further again. */
internal val ColorScheme.control: Color
    get() = if (background.luminance() > 0.5f) Color.White.copy(alpha = 0.75f).compositeOver(card)
    else onSurface.copy(alpha = 0.07f).compositeOver(card)

/** The edge of a control. */
internal val ColorScheme.controlLine: Color get() = onSurface.copy(alpha = 0.14f)

/** The line around a card or between its rows: present, but only just. */
val ColorScheme.hairline: Color get() = onSurface.copy(alpha = 0.11f)
internal val ColorScheme.rowLine: Color get() = onSurface.copy(alpha = 0.07f)

private fun Color.compositeOver(background: Color): Color {
    val a = alpha
    return Color(
        red = red * a + background.red * (1 - a),
        green = green * a + background.green * (1 - a),
        blue = blue * a + background.blue * (1 - a),
    )
}

private fun count(n: Int) = "%,d".format(n)

@Composable
private fun Section(title: String, note: String? = null, content: @Composable () -> Unit) {
    Column {
        SectionLabel(title, Modifier.padding(start = 2.dp, bottom = 10.dp), note)
        content()
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.card),
        content = content,
    )
}

@Composable
private fun RowDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.rowLine)

/** How far a setting's own options are set in from it. */
private val NESTED_INSET = 22.dp

/** A [ToggleRow] that's one of the setting above's own options, set in from it. */
@Composable
private fun NestedToggleRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    Box(Modifier.padding(start = NESTED_INSET)) { ToggleRow(title, detail, checked, onChange) }

/** A divider above a nested row, starting where its text does. */
@Composable
private fun NestedDivider() = HorizontalDivider(Modifier.padding(start = NESTED_INSET + 14.dp), color = MaterialTheme.colorScheme.rowLine)

/**
 * A row of one card: what the setting is, an explanation under it, and the control that changes
 * it. [detailKey] is drawn as a keycap where it appears in [detail].
 */
@Composable
private fun SettingRow(
    title: String,
    detail: String? = null,
    detailMono: Boolean = false,
    detailKey: String? = null,
    /** A second, quieter line under [detail]. */
    note: String? = null,
    detailColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    control: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    val muted = detailColor
                    val before = detailKey?.takeIf { " $it " in detail }?.let { detail.substringBefore(" $it ") }
                    if (before != null) {
                        Text("$before ", style = MaterialTheme.typography.bodySmall, color = muted)
                        Keycap(detailKey.uppercase())
                        Text(" ${detail.substringAfter(" $detailKey ")}", style = MaterialTheme.typography.bodySmall, color = muted)
                    } else {
                        Text(
                            detail,
                            style = if (detailMono) MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)
                            else MaterialTheme.typography.bodySmall,
                            color = muted,
                            // a path keeps to one line, losing its middle; a sentence wraps
                            maxLines = if (detailMono) 1 else Int.MAX_VALUE,
                            overflow = if (detailMono) TextOverflow.MiddleEllipsis else TextOverflow.Clip,
                        )
                    }
                }
            }
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        control()
    }
}

@Composable
internal fun ToggleRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Box(Modifier.clickable { onChange(!checked) }) {
        SettingRow(title, detail) { Toggle(checked, onChange) }
    }
}

/** The small switch of the design, rather than Material's finger-sized one. */
@Composable
internal fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit) {
    SwitchIndicator(
        checked,
        Modifier.clickable(remember { MutableInteractionSource() }, indication = null) { onChange(!checked) }
            .pointerHoverIcon(PointerIcon.Hand),
    )
}

@Composable
internal fun SmallButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scheme = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.35f),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (hovered && enabled) scheme.onSurface.copy(alpha = 0.06f).compositeOver(scheme.control) else scheme.control)
            .border(1.dp, scheme.controlLine, RoundedCornerShape(8.dp))
            .hoverable(interaction, enabled)
            .clickable(interaction, indication = null, enabled = enabled, onClick = onClick)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

/** Keep language names readable even when the current interface language was guessed wrong. */
@Composable
internal fun InterfaceLanguageSelect(settings: Settings) {
    val codes = listOf<String?>(null) + InterfaceLanguage.options.keys
    val system = tr("System")
    val labels = codes.map { code ->
        if (code != null) InterfaceLanguage.options.getValue(code)
        else "$system · ${InterfaceLanguage.options.getValue(settings.deviceLanguage)}"
    }
    Select(labels[codes.indexOf(settings.uiLanguage)], labels, { settings.updateUiLanguage(codes[it]) }, width = 190.dp, menuHeight = 360.dp)
}

/** The language pickers. */
@Composable
private fun LanguageSelect(selected: String?, allowNone: Boolean, onSelect: (String?) -> Unit) {
    val options = (if (allowNone) listOf<String?>(null) else emptyList()) + SubtitleFiles.LANGUAGES.map { it.code }
    Select(
        text = selected?.let { languageLabel(it) } ?: tr("Off"),
        options = options.map { code -> code?.let { languageLabel(it) } ?: tr("Off") },
        onSelect = { onSelect(options[it]) },
        menuHeight = 360.dp,
    )
}

/** A control that looks like a select, with the menu of [options] under it. */
@Composable
internal fun Select(
    text: String,
    options: List<String>,
    onSelect: (Int) -> Unit,
    width: Dp = 150.dp,
    muted: Boolean = false,
    menuHeight: Dp = Dp.Unspecified,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        val scheme = MaterialTheme.colorScheme
        Row(
            Modifier.width(width)
                .clip(RoundedCornerShape(8.dp))
                .background(scheme.control)
                .border(1.dp, scheme.controlLine, RoundedCornerShape(8.dp))
                .clickable { open = true }
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(start = 10.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (muted) scheme.onSurfaceVariant else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("▾", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = if (menuHeight == Dp.Unspecified) Modifier else Modifier.heightIn(max = menuHeight),
        ) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(text = { Text(option) }, onClick = { onSelect(index); open = false })
            }
        }
    }
}

/** A one-line text box in the style of [Select]; [onChange] runs on every edit. */
@Composable
internal fun TextInput(
    value: String,
    onChange: (String) -> Unit,
    width: Dp = 220.dp,
    placeholder: String = "",
    modifier: Modifier = Modifier,
    password: Boolean = false,
    onSubmit: (() -> Unit)? = null,
    /** A fixed height, with the text centred in it, rather than the text's own. */
    height: Dp = Dp.Unspecified,
    radius: Dp = 8.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodySmall.copy(color = scheme.onSurface)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(scheme.primary),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier.width(width).onPreviewKeyEvent {
            val enter = onSubmit != null && (it.key == Key.Enter || it.key == Key.NumPadEnter)
            if (enter && it.type == KeyEventType.KeyDown) onSubmit?.invoke()
            enter
        },
        decorationBox = { field ->
            Box(
                Modifier.fillMaxWidth()
                    .height(height)
                    .clip(RoundedCornerShape(radius))
                    .background(scheme.control)
                    .border(1.dp, scheme.controlLine, RoundedCornerShape(radius))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, style = style, color = scheme.onSurfaceVariant.copy(alpha = 0.6f))
                field()
            }
        },
    )
}

/** One of the dictionary reorder arrows. */
@Composable
private fun Arrow(glyph: String, enabled: Boolean, onClick: () -> Unit) {
    TextAction(
        glyph,
        onClick = onClick,
        enabled = enabled,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.width(20.dp),
    )
}

@Composable
internal fun Keycap(text: String) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = scheme.onSurface,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(scheme.control)
            .border(1.dp, scheme.controlLine, RoundedCornerShape(5.dp))
            .widthIn(min = 22.dp)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        textAlign = TextAlign.Center,
    )
}

private val Mono = androidx.compose.ui.text.font.FontFamily.Monospace
