package app.mizune.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.sources.ShowsAndFiles
import app.mizune.subs.sources.SourceClient
import app.mizune.subs.sources.SourceKind
import app.mizune.subs.sources.SourceLookup
import app.mizune.subs.sources.SubtitlePack
import app.mizune.subs.sources.SubtitleSource
import app.mizune.subs.sources.VideoQuery
import app.mizune.subs.sync.SubtitleSync
import app.mizune.subs.sync.SyncReference
import app.mizune.subs.sync.TrackTimings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private suspend fun <T> io(call: () -> T): T = withContext(Dispatchers.IO) { call() }

/** What Settings says about subtitle sources, under the list of them. */
val SUBTITLE_SOURCES_NOTE: String get() = tr("A subtitle source is a site where people share subtitle files. Mizune looks there when a video has no subtitles in the language you're studying, and you can search it from the player. Searches can include the title, season, episode and selected language. Tags stay on this device.")

/** Adds a subtitle source: its address and the user's token for it, checked before it's kept. */
@Composable
fun AddSubtitleSourceDialog(
    sources: SubtitleSources,
    views: SignInViews,
    onAdded: (SubtitleSource) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var downloadAddress by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(SourceKind.ShowsAndFiles) }
    var choseKind by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val ready = address.isNotBlank() && token.isNotBlank() && !checking

    fun add() {
        if (!ready) return
        val key = token
        val client = sources.client(name, address, key, kind, downloadAddress.trim().ifBlank { null }, parseTags(tags))
        if (client.source.apiBase == null || client.source.fileBase == null) {
            problem = tr("Check the API and download addresses.")
            return
        }
        checking = true
        problem = null
        scope.launch {
            val failure = io { runCatching { client.check() }.exceptionOrNull() }
            if (failure != null) {
                problem = when {
                    failure is SourceClient.Refused && failure.unsupportedApi ->
                        if (kind == SourceKind.ShowsAndFiles) {
                            tr("No show-list API responded. Check the address or select SubDL API.")
                        } else {
                            tr("No SubDL API responded. Check the API address.")
                        }
                    else -> sourceProblem(failure, client.source.name)
                }
                checking = false
                return@launch
            }
            io { runCatching { sources.add(client, key) } }
                .onSuccess {
                    onDismiss()
                    onAdded(it)
                }
                .onFailure {
                    sources.logError("add subtitle source", it)
                    problem = tr("Mizune couldn't keep the token on this device.")
                    checking = false
                }
        }
    }

    views.Dialog(
        title = tr("Add a subtitle source"),
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            views.SecondaryAction(tr("Cancel"), onDismiss)
            views.MainAction(if (checking) tr("Checking…") else tr("Add"), ready, ::add)
        },
    ) {
        MenuSegments(listOf(tr("Shows and files"), tr("SubDL API")), kind.ordinal, Modifier.padding(top = 12.dp)) {
            if (!checking) {
                kind = SourceKind.entries[it]
                choseKind = true
                problem = null
            }
        }
        Label(tr("API address"))
        views.Input(address, {
            if (!checking) {
                address = it
                if (!choseKind) kind = SubtitleSource.suggestedKind(it) ?: SourceKind.ShowsAndFiles
                problem = null
            }
        }, if (kind == SourceKind.LanguageSearch) "https://subtitles.example/api/v1" else "https://subtitles.example", false, Modifier, ::add)
        Label(tr("Download address (optional)"))
        val downloadHint = if (kind == SourceKind.LanguageSearch && SubtitleSource.defaultDownloadAddress(address) != null) {
            tr("Leave blank for SubDL")
        } else {
            tr("Only if provided separately")
        }
        views.Input(downloadAddress, {
            if (!checking) {
                downloadAddress = it
                problem = null
            }
        }, downloadHint, false, Modifier, ::add)
        Label(tr("API token or key"))
        views.Input(token, { if (!checking) { token = it; problem = null } }, "", true, Modifier, ::add)
        Label(tr("Name (optional)"))
        views.Input(name, { if (!checking) name = it }, "", false, Modifier, ::add)
        SourceTagsField(views, tags, { if (!checking) tags = it }, ::add)
        problem?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = views.warning, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

private fun parseTags(value: String) = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

@Composable
private fun SourceTagsField(views: SignInViews, value: String, onChange: (String) -> Unit, submit: () -> Unit) {
    Label(tr("Tags (optional, comma-separated)"))
    views.Input(value, onChange, "", false, Modifier, submit)
}

@Composable
fun EditSubtitleTagsDialog(sources: SubtitleSources, source: SubtitleSource, views: SignInViews, onDismiss: () -> Unit) {
    var tags by remember(source) { mutableStateOf(source.tags.joinToString(", ")) }
    val scope = rememberCoroutineScope()
    fun save() {
        scope.launch {
            io { sources.updateTags(source, parseTags(tags)) }
            onDismiss()
        }
    }
    views.Dialog(
        title = source.name,
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            views.SecondaryAction(tr("Cancel"), onDismiss)
            views.MainAction(tr("Save"), true, ::save)
        },
    ) {
        SourceTagsField(views, tags, { tags = it }, ::save)
    }
}

/** Asks before [source] is taken away. */
@Composable
fun RemoveSubtitleSourceDialog(source: SubtitleSource, views: SignInViews, onDismiss: () -> Unit, onRemove: () -> Unit) {
    views.Dialog(
        title = tr("Remove {0}?", source.name),
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            views.SecondaryAction(tr("Cancel"), onDismiss)
            views.MainAction(tr("Remove"), true, onRemove)
        },
    ) {
        DialogParagraph(tr("Mizune forgets this source and your token for it. Subtitles already chosen from it stay with their videos."))
    }
}

@Composable
private fun SubtitleSearchBar(
    title: String,
    onTitleChange: (String) -> Unit,
    enabled: Boolean,
    expanded: Boolean,
    onSearch: () -> Unit,
    source: @Composable (Modifier) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    val focus = LocalFocusManager.current
    val input = remember { MutableInteractionSource() }
    val focused by input.collectIsFocusedAsState()
    val outline by animateColorAsState(if (focused || expanded) scheme.primary else scheme.outlineVariant, tween(150))
    val canSearch = enabled && title.isNotBlank()
    fun submit() {
        if (canSearch) {
            focus.clearFocus()
            onSearch()
        }
    }

    Row(
        Modifier.fillMaxWidth().height(LocalMenuRowHeight.current).clip(shape)
            .background(scheme.onSurface.copy(alpha = 0.04f)).border(1.dp, outline, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        source(Modifier.weight(0.64f).fillMaxHeight())
        Spacer(Modifier.width(1.dp).fillMaxHeight(0.55f).background(scheme.outlineVariant))
        BasicTextField(
            value = title,
            onValueChange = onTitleChange,
            modifier = Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = tr("Show title") },
            enabled = enabled,
            singleLine = true,
            interactionSource = input,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            decorationBox = { field ->
                Box(Modifier.fillMaxSize().padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (title.isEmpty()) Text(tr("Show title"), style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
        )
        Box(
            Modifier.width(maxOf(40.dp, LocalMenuRowHeight.current)).fillMaxHeight()
                .background(scheme.primary.copy(alpha = if (canSearch) 0.12f else 0.04f))
                .clickable(enabled = canSearch, role = Role.Button, onClick = ::submit)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { contentDescription = tr("Search") },
            contentAlignment = Alignment.Center,
        ) {
            SearchIcon(if (canSearch) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.5f))
        }
    }
}

/** The menu floats over the results so opening it never resizes the picker. */
@Composable
private fun SourceDropdown(
    sources: List<SubtitleSource>,
    current: SubtitleSource?,
    expanded: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (SubtitleSource) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val angle by animateFloatAsState(if (expanded) 270f else 90f, tween(160))
    val label = current?.name ?: if (sources.isEmpty()) tr("+ Add source") else tr("Source")
    Box(modifier) {
        Row(
            Modifier.fillMaxSize()
                .clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics {
                    contentDescription = tr("Subtitle source")
                    stateDescription = if (expanded) tr("Expanded") else tr("Collapsed")
                }
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Crossfade(label, Modifier.weight(1f), animationSpec = tween(150)) {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (sources.isNotEmpty()) {
                Text("›", Modifier.rotate(angle), style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
            }
        }
        // Material anchors its scale and fade animation to the edge nearest the trigger.
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            offset = DpOffset(0.dp, 4.dp),
            modifier = Modifier.width(216.dp).heightIn(max = 240.dp),
            shape = RoundedCornerShape(10.dp),
            containerColor = scheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f)),
        ) {
            for (item in sources) {
                val selected = current?.id == item.id
                DropdownMenuItem(
                    modifier = Modifier.height(LocalMenuRowHeight.current),
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(item.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium)
                            if (item.tags.isNotEmpty()) {
                                Text(item.tags.joinToString(" · "), Modifier.widthIn(max = 88.dp), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant)
                            }
                            if (selected) Text("✓", color = scheme.primary)
                        }
                    },
                    onClick = { onSelect(item) },
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                modifier = Modifier.height(LocalMenuRowHeight.current),
                text = { Text(tr("+ Add a source…"), style = MaterialTheme.typography.bodyMedium, color = scheme.primary) },
                onClick = onAdd,
            )
        }
    }
}

@Composable
private fun LanguageFilter(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val ink by animateColorAsState(
        when {
            hovered || pressed -> scheme.onSurface
            focused -> scheme.primary
            else -> scheme.onSurfaceVariant
        },
        tween(120),
    )
    Row(
        Modifier.height(LocalMenuRowHeight.current).alpha(if (enabled) 1f else 0.5f)
            .hoverable(interaction, enabled)
            .toggleable(checked, interaction, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SwitchIndicator(checked, pressed = pressed)
        Text(tr("Filter by language"), style = MaterialTheme.typography.bodySmall, color = ink)
    }
}

/** The list owns its scroll area. On a short, wide screen it gets the full height beside the controls. */
@Composable
private fun SubtitlePickerDialog(
    context: String,
    onDismiss: () -> Unit,
    controls: @Composable () -> Unit,
    results: @Composable () -> Unit,
    timing: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        val scheme = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(20.dp)
        BoxWithConstraints(Modifier.padding(12.dp)) {
            val wide = maxHeight < 560.dp && maxWidth >= 620.dp
            Column(
                Modifier.widthIn(max = if (wide) 880.dp else 504.dp).heightIn(max = 680.dp).fillMaxSize()
                    .clip(shape).background(scheme.surface).border(1.dp, scheme.outlineVariant, shape)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                @Composable
                fun heading() {
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Find subtitles"), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        Text(context, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                @Composable
                fun footer() {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
                }
                if (wide) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f)) {
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                heading()
                                controls()
                                Spacer(Modifier.height(10.dp))
                                timing()
                            }
                            footer()
                        }
                        Box(Modifier.weight(1f)) { results() }
                    }
                } else {
                    heading()
                    controls()
                    Box(Modifier.weight(1f).padding(top = 8.dp)) { results() }
                    timing()
                    footer()
                }
            }
        }
    }
}

@Composable
fun UseSubtitleSourceDialog(
    sources: SubtitleSources,
    query: VideoQuery,
    player: TimedPlayer,
    views: SignInViews,
    selectionScope: CoroutineScope,
    reference: () -> SyncReference.Timing?,
    studyLanguage: String,
    translationLanguage: String?,
    onTrack: (SubtitleTrack, Boolean) -> SubtitleTrack,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(sources.pickerSource()) }
    var expanded by remember { mutableStateOf(false) }
    val current = source
    val sourceName = current?.name.orEmpty()
    var active by remember(current) { mutableStateOf<SourceLookup?>(null) }
    var tokenProblem by remember(current) { mutableStateOf(false) }
    LaunchedEffect(current) {
        if (current == null) return@LaunchedEffect
        active = io { runCatching { sources.lookup(current) }.getOrNull() }
        tokenProblem = active == null
    }
    val lookup = active
    val packPicker = rememberSubtitlePackPicker(views)
    var typed by remember { mutableStateOf(query.show) }
    // the name searched for: the video's, until the user types another and searches
    var name by remember { mutableStateOf(query.show) }
    val studyTrack by player.primary.collectAsState()
    val translationTrack by player.secondary.collectAsState()
    val hasStudy = studyTrack != null
    val hasTranslation = translationTrack != null
    var asTranslation by remember { mutableStateOf(translationLanguage != null && hasStudy && !hasTranslation) }
    val language = if (asTranslation) translationLanguage ?: studyLanguage else studyLanguage
    var filter by remember { mutableStateOf(true) }
    val selectedLanguage = language.takeIf { filter }
    // List APIs already return every language. Only a server-side filter needs another request.
    val searchQuery = query.copy(language = selectedLanguage.takeIf { current?.kind == SourceKind.LanguageSearch })
    var attempt by remember { mutableStateOf(0) }
    var shows by remember(lookup, searchQuery, name, attempt) { mutableStateOf<List<ShowsAndFiles.Entry>?>(null) }
    var show by remember(lookup, searchQuery, name, attempt) { mutableStateOf<ShowsAndFiles.Entry?>(null) }
    var choices by remember(lookup, searchQuery, show, attempt) { mutableStateOf<SourceLookup.Choices?>(null) }
    val files = choices?.files
    var changingShow by remember(lookup) { mutableStateOf(false) }
    var trouble by remember(lookup, searchQuery, name, attempt, selectedLanguage) { mutableStateOf<String?>(null) }
    var request by remember { mutableStateOf<SourcePick?>(null) }
    val selections = remember { mutableStateMapOf<Boolean, SourceSelection>() }
    val selected = selections[asTranslation]?.takeIf { it.pick.sourceId == current?.id }
    val pending = request
    val showProgress = showTimingProgress(pending != null, pending)

    LaunchedEffect(lookup, searchQuery, name, attempt) {
        if (lookup == null) return@LaunchedEffect
        io { runCatching { lookup.shows(searchQuery, name, suggestClosest = false) } }
            .onSuccess { (all, likeliest) ->
                shows = all
                show = likeliest
            }
            .onFailure {
                shows = emptyList()
                show = null
                trouble = SourceClient.explain(it, sourceName)
            }
    }
    LaunchedEffect(lookup, searchQuery, show, attempt) {
        if (lookup == null) return@LaunchedEffect
        val chosen = show ?: return@LaunchedEffect
        io { runCatching { lookup.choices(chosen, searchQuery) } }
            .onSuccess { choices = it }
            .onFailure {
                choices = SourceLookup.Choices(emptyList(), false)
                trouble = SourceClient.explain(it, sourceName)
            }
    }

    fun addSource() {
        expanded = false
        adding = true
    }

    fun openSources() {
        if (sources.sources.isEmpty()) addSource() else expanded = true
    }

    fun search() {
        if (request != null || typed.isBlank()) return
        if (lookup == null) {
            openSources()
            return
        }
        expanded = false
        changingShow = typed.trim() != name
        name = typed.trim()
        attempt++
    }

    fun lineUp(pick: SourcePick, track: SubtitleTrack) {
        pick.track = track
        val original = player.original(track)
        val study = studyTrack?.takeIf { pick.asTranslation && it !== track && it.cues.isNotEmpty() }
        selectionScope.launch {
            var signal: FloatArray? = null
            val timing = io {
                sources.lineUp(player.timingKey, original) {
                    (study?.let(::studyReference) ?: reference())?.also { signal = it.signal }
                }
            }
            if (request === pick) {
                val displayed = if (timing == null) track else player.retime(track)
                selections[pick.asTranslation] = SourceSelection(pick, displayed, timing, signal)
                request = null
            }
        }
    }

    fun choose(entry: ShowsAndFiles.Entry, file: ShowsAndFiles.File) {
        if (request != null || lookup == null) return
        val pick = SourcePick(file.url, asTranslation, lookup.source.id)
        val declaredLanguage = file.language ?: knownFileLanguage(file.name)
        request = pick
        trouble = null
        scope.launch {
            runCatching {
                val bytes = io { lookup.download(entry, file, query) }
                val member = if (file.archive) {
                    packPicker.select(query.copy(language = selectedLanguage)) { bytes.inputStream() } ?: run {
                        request = null
                        return@launch
                    }
                } else null
                io {
                    sources.choose(
                        player.timingKey, member?.name ?: file.name, member?.bytes ?: bytes,
                        language, member?.language ?: declaredLanguage,
                    )
                }
            }.onSuccess { track ->
                if (track == null) {
                    trouble = tr("Mizune couldn't read {0}.", file.name)
                    request = null
                } else {
                    // Fine tuning is shared. Adding the translation must not move the study track.
                    if (!pick.asTranslation) player.shiftOffset(-player.offset.value)
                    lineUp(pick, onTrack(track, pick.asTranslation))
                }
            }.onFailure {
                trouble = if (it is SubtitlePack.Invalid) it.message?.let { message -> tr(message) } else sourceProblem(it, sourceName)
                request = null
            }
        }
    }

    fun selectSource(item: SubtitleSource) {
        if (request != null) return
        sources.rememberPickerSource(item)
        source = item
        expanded = false
        if (typed.isNotBlank()) name = typed.trim()
    }

    if (adding) {
        AddSubtitleSourceDialog(sources, views, onAdded = ::selectSource) { adding = false }
        return
    }

    val episode = query.episode.takeUnless { query.movie }
    val emptyMessage = if (selectedLanguage == null) tr("No readable subtitle files found.")
        else tr("No {0} files found. Turn off Filter by language to see all files.", languageLabel(selectedLanguage))
    val scroll = remember(lookup, name, selectedLanguage, attempt) { ScrollState(0) }
    SubtitlePickerDialog(
        context = listOfNotNull(
            query.season?.takeIf { !query.movie }?.let { tr("Season {0}", it) },
            episode?.let { tr("Episode {0}", it) },
        ).joinToString(" · "),
        onDismiss = onDismiss,
        actions = {
            LanguageFilter(filter, enabled = request == null) { filter = it }
            Spacer(Modifier.weight(1f))
            views.MainAction(tr("Done"), true, onDismiss)
        },
        controls = {
            SubtitleSearchBar(typed, { typed = it }, request == null, expanded, ::search) { modifier ->
                SourceDropdown(
                    sources.sources, current, expanded, request == null,
                    onOpen = ::openSources,
                    onDismiss = { expanded = false },
                    onSelect = ::selectSource,
                    onAdd = ::addSource,
                    modifier = modifier,
                )
            }

            if (translationLanguage != null) {
                MenuSegments(
                    listOf(tr("Study · {0}", languageLabel(studyLanguage)), tr("Translation · {0}", languageLabel(translationLanguage))),
                    if (asTranslation) 1 else 0,
                    Modifier.padding(top = 8.dp),
                    completed = listOf(hasStudy, hasTranslation),
                ) { if (request == null) asTranslation = it == 1 }
            }
        },
        results = {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 8.dp)) {
                val chosen = show
                val chosenTitle = chosen?.let { it.japaneseName ?: it.name }
                val canChangeShow = shows.orEmpty().size > 1
                if (chosenTitle != null && (chosenTitle != typed.trim() || canChangeShow)) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            chosenTitle, style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (canChangeShow) {
                            views.TextAction(if (changingShow) tr("Hide shows") else tr("Other shows"), Modifier) {
                                if (request == null) changingShow = !changingShow
                            }
                        }
                    }
                }
                if (tokenProblem) Note(tr("Can't read the token for {0}. Add the source again.", sourceName))
                if (current == null) Note(tr("Add a source to search."))
                MenuExpansion(current != null && !tokenProblem && (chosen == null || changingShow)) {
                    Crossfade(shows, animationSpec = tween(180)) { entries ->
                        when {
                            entries == null -> Note(tr("Looking…"))
                            entries.isEmpty() -> if (trouble == null) {
                                Note(if (searchQuery.language != null) emptyMessage else tr("No results for “{0}” on {1}.", name, sourceName))
                            }
                            else -> Column(Modifier.padding(top = 6.dp)) {
                                views.Choices {
                                    entries.forEach { entry ->
                                        val title = entry.japaneseName ?: entry.name
                                        val detail = listOfNotNull(
                                            (entry.englishName ?: entry.name).takeIf { it != title && it.isNotBlank() },
                                            tr("Film").takeIf { entry.movie },
                                        ).joinToString(" · ")
                                        views.Choice(title, detail, entry.id == chosen?.id, false) {
                                            if (request == null && entries === shows) {
                                                if (chosen?.id != entry.id) {
                                                    trouble = null
                                                    show = entry
                                                }
                                                changingShow = false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                MenuExpansion(trouble != null) {
                    Text(trouble.orEmpty(), style = MaterialTheme.typography.bodySmall, color = views.warning)
                }

                if (chosen != null) {
                    when {
                        episode != null && choices?.wholeSeason == true -> Label(tr("Showing all files · No match for episode {0}", episode))
                        changingShow -> Label(tr("Files"))
                    }
                    Crossfade(files, animationSpec = tween(180)) { found ->
                        when {
                            found == null -> Note(tr("Looking…"))
                            found.isEmpty() -> Note(emptyMessage)
                            else -> {
                                val candidates = remember(found, language, selectedLanguage) {
                                    found.map { it to (it.language ?: knownFileLanguage(it.name)) }
                                        .filter { (file, tag) -> selectedLanguage == null || tag == selectedLanguage || (tag == null && file.archive) }
                                        .sortedBy { (_, tag) -> tag != language }
                                }
                                if (candidates.isEmpty()) Note(emptyMessage) else views.Choices {
                                    candidates.forEach { (file, tag) ->
                                        val checked = selected?.url == file.url || (showProgress && pending?.url == file.url && pending.track != null)
                                        val detail = listOfNotNull(
                                            tag?.let(::languageLabel),
                                            file.episode?.let { tr("Episode {0}", it) },
                                            when {
                                                file.archive && file.pack != null -> tr("Season ZIP")
                                                file.archive -> "ZIP"
                                                file.pack != null -> tr("Season pack")
                                                else -> null
                                            },
                                            size(file.size).ifEmpty { null },
                                        ).joinToString(" · ")
                                        views.Choice(file.name, detail, checked, false) {
                                            if (found === files && chosen == show) choose(chosen, file)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        timing = {
            MenuExpansion(showProgress || selected != null) {
                val running = pending?.track.takeIf { showProgress }
                val choice = selected
                val action = when {
                    running != null -> TimingRow.Action.Stop
                    choice?.canUndo == true -> TimingRow.Action.Undo
                    asTranslation && studyTrack?.cues?.isNotEmpty() == true -> TimingRow.Action.SyncToStudy
                    choice?.timing == TrackTimings.Timing.Unsure -> TimingRow.Action.TryAgain
                    else -> TimingRow.Action.LineUp
                }
                SourceTimingPreview(
                    player = player,
                    track = running ?: choice?.track,
                    cueIdentity = if (running != null) pending else choice?.pick,
                    correction = (choice?.timing as? TrackTimings.Timing.Moved)?.result.takeIf { running == null || pending === choice?.pick },
                    signal = choice?.signal.takeIf { running == null || pending?.url == choice?.url },
                    detail = when {
                        running != null -> tr("Lining up…")
                        showProgress -> tr("Downloading…")
                        else -> choice?.detail.orEmpty()
                    },
                    action = action,
                    actionEnabled = running != null || (choice != null && request == null),
                    nudgingEnabled = choice != null && request == null,
                    onAction = {
                        when {
                            running != null && pending != null -> {
                                if (sources.stop(player.timingKey, running.key)) {
                                    selections[pending.asTranslation] = SourceSelection(pending, running, null, choice?.signal.takeIf { choice?.url == pending.url })
                                    request = null
                                }
                            }
                            choice == null || request != null -> Unit
                            choice.canUndo -> selections[asTranslation] = choice.copy(track = undoLineUp(sources, player, choice.track), timing = null)
                            else -> {
                                val pick = SourcePick(choice.url, asTranslation, choice.pick.sourceId)
                                request = pick
                                lineUp(pick, choice.track)
                            }
                        }
                    },
                )
            }
        },
    )
}

private class SourcePick(val url: String, val asTranslation: Boolean, val sourceId: String) {
    var track by mutableStateOf<SubtitleTrack?>(null)
}

private data class SourceSelection(
    val pick: SourcePick,
    val track: SubtitleTrack,
    val timing: TrackTimings.Timing?,
    val signal: FloatArray?,
) {
    val url get() = pick.url
    val canUndo get() = (timing as? TrackTimings.Timing.Moved)?.result?.unmoved == false
    val detail get() = when (val value = timing) {
        is TrackTimings.Timing.Moved -> if (value.result.unmoved) tr("Already in time") else tr("Lined up · {0}", value.result.describe { tr(it) })
        TrackTimings.Timing.Unsure -> tr("No clear timing match")
        else -> tr("Original timing")
    }
}

@Composable
private fun SourceTimingPreview(
    player: TimedPlayer,
    track: SubtitleTrack?,
    cueIdentity: Any?,
    correction: SubtitleSync.Result?,
    signal: FloatArray?,
    detail: String,
    action: TimingRow.Action,
    actionEnabled: Boolean,
    nudgingEnabled: Boolean,
    onAction: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val position by player.position.collectAsState()
    val offset by player.offset.collectAsState()
    val shape = RoundedCornerShape(10.dp)
    HorizontalDivider(Modifier.padding(bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(shape).background(scheme.onSurface.copy(alpha = 0.045f))) {
        TimingActionRow(tr("Subtitle timing"), detail, action, actionEnabled, scheme.onSurfaceVariant, onAction)
        SpeechStrip(
            speech = signal,
            before = track?.let(player::original)?.cues.orEmpty(),
            correction = correction,
            offset = offset,
            position = position,
            listening = action == TimingRow.Action.Stop,
            onNudge = if (nudgingEnabled) player::shiftOffset else null,
            modifier = Modifier.padding(horizontal = 10.dp).clip(RoundedCornerShape(6.dp))
                .background(scheme.onSurface.copy(alpha = 0.055f))
                .semantics { contentDescription = tr("Subtitle timing preview") },
            animateInitialCorrection = true,
            cueIdentity = cueIdentity,
        )
        Row(
            Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("Fine-tune"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            TimingNudge(offset, enabled = nudgingEnabled, onShift = player::shiftOffset)
        }
    }
}

private fun knownFileLanguage(name: String): String? =
    SubtitleFiles.codeForTag(SubtitleFiles.sidecarLanguageTag(name))
        ?.takeIf { SubtitleFiles.language(it) != null }
        ?: fileLanguageLabel.findAll(name.substringBeforeLast('.')).mapNotNull { match ->
            val label = (match.groups[1]?.value ?: match.groups[2]?.value).orEmpty().trim()
            val code = SubtitleFiles.codeForTag(label)
            SubtitleFiles.LANGUAGES.firstOrNull { it.code == code || it.name.equals(label, ignoreCase = true) }?.code
        }.lastOrNull()

private val fileLanguageLabel = Regex("""\[([^\]]+)]|\(([^)]+)\)""")


private fun size(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 -> "$bytes bytes"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

@Composable
private fun Label(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 5.dp),
)

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 10.dp),
)
