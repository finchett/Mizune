package app.mizune.desktop

import app.mizune.ui.Scrollbar
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.anki.AnkiConnect
import app.mizune.anki.MizuneNoteType
import app.mizune.browser.ExtensionEngine.AnkiStart
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryInfo
import app.mizune.library.isVideoName
import app.mizune.subs.SubtitleFiles
import app.mizune.ui.AppTheme
import app.mizune.update.Updates
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The first launch: a hello, then the few things worth choosing before the first video (a look,
 * the peek language, the video folder, dictionaries, Anki, word highlighting, the browser extension), then a thank-you. Everything here can be changed later in
 * Settings, so every step can be skipped.
 */
@Composable
fun Onboarding(app: DesktopApp, onFinish: () -> Unit, start: OnboardingStep = OnboardingStep.Welcome) {
    var step by remember { mutableStateOf(start) }
    val scheme = MaterialTheme.colorScheme
    fun go(to: OnboardingStep) { step = to }
    // a store opened, or the extension already talking to the app
    var gotExtension by remember { mutableStateOf(BrowserHost.everConnected(app.dataDir)) }

    // no header here, so the page itself moves the window where the app draws the frame
    Box(Modifier.fillMaxSize().background(scheme.background).movesWindow()) {
        Column(
            Modifier.fillMaxSize().padding(top = HeaderHeight, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StepDots(step)
            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val sign = if (forward) 1 else -1
                    (fadeIn(tween(260, delayMillis = 60)) + slideInHorizontally(tween(340)) { sign * it / 8 }) togetherWith
                        (fadeOut(tween(160)) + slideOutHorizontally(tween(340)) { -sign * it / 8 })
                },
                label = "onboarding",
            ) { shown ->
                val scroll = rememberScrollState()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().verticalScroll(scroll), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 580.dp).padding(horizontal = 32.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            when (shown) {
                                OnboardingStep.Welcome -> WelcomeStep(onStart = { go(OnboardingStep.Look) })
                                OnboardingStep.Look -> LookStep(app)
                                OnboardingStep.Peek -> PeekStep(app)
                                OnboardingStep.Videos -> VideosStep(app)
                                OnboardingStep.Dictionaries -> DictionariesStep(app)
                                OnboardingStep.Anki -> AnkiStep(app)
                                OnboardingStep.Words -> WordsStep(app.settings)
                                OnboardingStep.Browser -> BrowserStep(onOpened = { gotExtension = true })
                                OnboardingStep.Done -> DoneStep(app)
                            }
                        }
                    }
                    Scrollbar(scroll)
                }
            }
            if (step != OnboardingStep.Welcome) {
                Footer(
                    onBack = { go(OnboardingStep.entries[step.ordinal - 1]) },
                    next = when (step) {
                        OnboardingStep.Videos -> if (app.settings.libraryRoot == null && app.servers.accounts.isEmpty()) "Skip for now" else "Continue"
                        OnboardingStep.Anki -> "Continue"
                        OnboardingStep.Browser -> if (gotExtension) "Continue" else "Maybe later"
                        OnboardingStep.Done -> "Start watching"
                        else -> "Continue"
                    },
                    onNext = {
                        when (step) {
                            OnboardingStep.Done -> onFinish()
                            else -> go(OnboardingStep.entries[step.ordinal + 1])
                        }
                    },
                )
            }
        }
        if (step == OnboardingStep.Done) Confetti(Modifier.fillMaxSize())
    }
}

enum class OnboardingStep { Welcome, Look, Peek, Videos, Dictionaries, Anki, Words, Browser, Done }

// ---- the steps ----

@Composable
private fun ColumnScope.WelcomeStep(onStart: () -> Unit) {
    Mascot(170.dp)
    Spacer(Modifier.height(18.dp))
    Eyebrow("ようこそ")
    Headline("Welcome to Mizune")
    Spacer(Modifier.height(12.dp))
    Body(
        "Watch the shows you love in Japanese, look up any word with a click, and keep the ones " +
            "you want as flashcards. A minute of setting up and you're watching.",
    )
    Spacer(Modifier.height(30.dp))
    BigButton("Let's get started", onStart)
}

@Composable
private fun ColumnScope.LookStep(app: DesktopApp) {
    Eyebrow("Step 1 of 7")
    Headline("Pick a look")
    Spacer(Modifier.height(10.dp))
    Body("Your eyes, your call. Auto follows your computer's light and dark mode.")
    Spacer(Modifier.height(26.dp))
    ThemePicker(app.settings)
}

@Composable
private fun ColumnScope.PeekStep(app: DesktopApp) {
    val settings = app.settings
    LaunchedEffect(Unit) {
        // a first guess: the computer's own language, when it's one on offer
        if (!settings.peekLanguageChosen) {
            SubtitleFiles.codeForTag(Locale.getDefault().toLanguageTag())
                ?.takeIf { SubtitleFiles.language(it) != null && it != settings.targetLanguage }
                ?.let(settings::updatePeekLanguage)
        }
    }
    Eyebrow("Step 2 of 7")
    Headline("Peek in your language")
    Spacer(Modifier.height(10.dp))
    Body(
        "Stuck on a line? Hold i and it shows in a language you know. Pick yours, or turn peeking " +
            "off if you'd rather not be tempted.",
    )
    Spacer(Modifier.height(24.dp))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SubtitleFiles.LANGUAGES.filter { it.code != settings.targetLanguage }.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { language ->
                    LanguageTile(language.name, language.native.takeIf { it != language.name }, settings.peekLanguage == language.code, Modifier.weight(1f)) {
                        settings.updatePeekLanguage(language.code)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(4.dp))
        LanguageTile("No peeking", "Holding i shows nothing. For the strong-willed.", settings.peekLanguage == null, Modifier.fillMaxWidth()) {
            settings.updatePeekLanguage(null)
        }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        settings.peekLanguage?.let(::peekLanguageNote) ?: "You can change this any time in Settings › General.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ColumnScope.VideosStep(app: DesktopApp) {
    val settings = app.settings
    val folder = settings.libraryRoot?.let(::File)
    var count by remember(folder) { mutableStateOf<Int?>(null) }
    LaunchedEffect(folder) { if (folder != null) count = withContext(Dispatchers.IO) { countVideos(folder) } }
    Eyebrow("Step 3 of 7")
    Headline("Where do your videos live?")
    Spacer(Modifier.height(10.dp))
    Body(
        "Pick the folder that holds your shows. Each folder inside becomes a series, and subtitles " +
            "sitting next to a video are found on their own.",
    )
    Spacer(Modifier.height(26.dp))
    val choose = {
        chooseFolder(folder)?.let { settings.updateLibraryRoot(it.path) }
        Unit
    }
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        Modifier.fillMaxWidth().height(168.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.primary.copy(alpha = if (hovered) 0.09f else 0.05f))
            .dashedBorder(if (folder == null) scheme.primary.copy(alpha = 0.45f) else Color.Transparent)
            .border(1.dp, if (folder != null) scheme.primary.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(16.dp))
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = choose)
            .pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FolderIcon(scheme.primary, filled = folder != null)
            if (folder == null) {
                Text("Choose a folder", style = MaterialTheme.typography.titleMedium, color = scheme.primary)
                Text("Anywhere on this computer or a drive", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            } else {
                Text(folder.name.ifEmpty { folder.path }, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    when (val n = count) {
                        null -> "Looking for videos…"
                        0 -> "No videos in here yet, and that's fine"
                        1 -> "1 video found"
                        else -> "${if (n >= MAX_COUNT) "$MAX_COUNT+" else n} videos found"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
                Text("Change…", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Watching from Plex or Jellyfin?", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        TextAction("Add a server instead", { app.servers.openSignIn() }, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ColumnScope.DictionariesStep(app: DesktopApp) {
    var installed by remember { mutableStateOf<List<DictionaryInfo>>(emptyList()) }
    val setup by app.setupStatus.collectAsState()
    val installs by app.catalogInstalls.collectAsState()
    LaunchedEffect(setup, installs) { installed = withContext(Dispatchers.IO) { app.database.dictionaries() } }
    Eyebrow("Step 4 of 7")
    Headline("Your dictionaries")
    Spacer(Modifier.height(10.dp))
    Body(
        "Words are looked up in dictionaries kept on this computer. JMdict comes built in, and a " +
            "frequency list and a dictionary of names are downloaded from their makers.",
    )
    Spacer(Modifier.height(24.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        DictionaryRow(
            name = "JMdict",
            detail = "The free Japanese–English dictionary everything else builds on.",
            badge = "Built in",
            trailing = { Status(setup ?: "Installed", done = setup == null) },
        )
        // nothing to choose: they're sent for as the app first starts
        for (entry in DictionaryCatalog.DEFAULTS) {
            Divider()
            val state = installs[entry.id]
            val fetch = { app.installFromCatalog(listOf(entry)) }
            DictionaryRow(
                name = entry.name,
                detail = entry.description,
                badge = null,
                trailing = {
                    when {
                        state is DesktopApp.CatalogInstall.Failed -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            InstallStatus(state)
                            TextAction("Try again", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, onClick = fetch)
                        }
                        state != null && state != DesktopApp.CatalogInstall.Done -> InstallStatus(state)
                        DictionaryCatalog.installed(entry, installed) != null -> Status("Installed", done = true)
                        // (the setup's being gone through again on an install that never sent for it, or it was removed)
                        else -> TextAction("Download", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, onClick = fetch)
                    }
                },
            )
        }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        "Jitendex and any other Yomitan dictionary can be added in Settings › Dictionaries.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ColumnScope.AnkiStep(app: DesktopApp) {
    val settings = app.settings
    var collection by remember { mutableStateOf<Result<AnkiCollection>?>(null) }
    // asked again every couple of seconds until Anki answers, so setting it up shows here as it's done
    LaunchedEffect(settings.ankiUrl) {
        while (true) {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val anki = AnkiConnect(settings.ankiUrl)
                    anki.version()
                    AnkiCollection(anki.noteTypes(), anki.decks())
                }
            }
            collection = result
            if (result.isSuccess) break
            delay(2_000)
        }
    }
    val connected = collection?.getOrNull()
    val running = collection?.isSuccess
    // with cards on, what Settings › Anki would set up: Mizune's own note type and deck in Anki
    // if they're the ones chosen, and a source for each of the note type's fields
    var made by remember { mutableStateOf(false) }
    LaunchedEffect(connected, settings.ankiEnabled, settings.ankiNoteType, settings.ankiDeck) {
        if (connected == null || !settings.ankiEnabled) return@LaunchedEffect
        val noteType = settings.ankiNoteType
        val names = withContext(Dispatchers.IO) {
            runCatching {
                val anki = AnkiConnect(settings.ankiUrl)
                if (MizuneNoteType.ensure(anki, noteType, settings.ankiDeck)) made = true
                anki.fieldNames(noteType)
            }.getOrNull()
        } ?: return@LaunchedEffect
        settings.fillCardFormat(noteType, names)
    }
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf<AnkiStart?>(null) }
    val scheme = MaterialTheme.colorScheme
    Eyebrow("Step 5 of 7 · Optional")
    Headline("Make flashcards with Anki")
    Spacer(Modifier.height(10.dp))
    Body(
        "Look up a word, press A, and it becomes an Anki card with the sentence, its audio and a " +
            "still from the scene.",
    )
    Spacer(Modifier.height(24.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceVariant)) {
        // the question first, whether or not Anki's open yet
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Make Anki cards", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        !settings.ankiEnabled -> "Turn them on whenever you like, under Settings › Anki."
                        settings.ankiDeck == MizuneNoteType.DECK ->
                            if (made) "Mizune made a deck for them in Anki, called Mizune." else "They go in the Mizune deck."
                        else -> "They go in ${settings.ankiDeck}."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            Toggle(settings.ankiEnabled, settings::updateAnkiEnabled)
        }
        if (settings.ankiEnabled) {
            Divider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val dot = when (running) {
                    true -> scheme.primary
                    false -> scheme.onSurfaceVariant.copy(alpha = 0.5f)
                    null -> scheme.onSurfaceVariant.copy(alpha = 0.25f)
                }
                Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        when (running) {
                            true -> "Anki is open and ready"
                            false -> if (opening == AnkiStart.Opening || opening == AnkiStart.Running) "Waiting for Anki…" else "Anki isn't answering"
                            null -> "Looking for Anki…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        when {
                            running == null -> "Cards go into Anki, a free flashcard app."
                            running == false && opening == AnkiStart.NotFound -> "Mizune couldn't find Anki. Get it below, then open it."
                            running == false -> "Cards need Anki, with the AnkiConnect add-on. Set it up now, or when you add your first card."
                            else -> "Mizune opens it when you add a card, if it's closed."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                if (running == false) {
                    TextAction("Open Anki", color = scheme.primary, onClick = {
                        scope.launch { opening = withContext(Dispatchers.IO) { AnkiLauncher.open() } }
                    })
                }
            }
            // the first time: Anki, then AnkiConnect, then Anki again so the add-on starts
            if (running == false) {
                Divider()
                AnkiSetupRow(1, "Get Anki, if you haven't already. It's free.") {
                    TextAction("apps.ankiweb.net ↗", color = scheme.primary, style = MaterialTheme.typography.bodySmall, onClick = { openInBrowser(ANKI_PAGE) })
                }
                Divider()
                AnkiSetupRow(2, "In Anki, choose Tools › Add-ons › Get Add-ons…, paste this code and click OK.") {
                    CodeChip(ANKICONNECT_CODE)
                }
                Divider()
                AnkiSetupRow(3, "Close Anki and open it again. This step notices once it's ready.") {}
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        "Cards go in a deck called Mizune, with Mizune's own note type, both made in Anki for you. " +
            "Choose others under Settings › Anki.",
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** One step of setting Anki up: its [number], what to do, and something to do it with. */
@Composable
private fun AnkiSetupRow(number: Int, text: String, trailing: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(scheme.onSurface.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            Text("$number", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = scheme.onSurface, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** AnkiConnect's code, copied with a click. */
@Composable
private fun CodeChip(code: String) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).background(scheme.onSurface.copy(alpha = 0.06f))
            .clickable {
                clipboard.setText(AnnotatedString(code))
                copied = true
                scope.launch { delay(1_500); copied = false }
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(code, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = scheme.onSurface)
        Text(if (copied) "Copied" else "Copy", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
    }
}

@Composable
private fun ColumnScope.WordsStep(settings: Settings) {
    Eyebrow("Step 6 of 7")
    Headline("Word highlighting")
    Spacer(Modifier.height(10.dp))
    Body("Choose which words stand out in Japanese subtitles and which words Mizune looks up first.")
    Spacer(Modifier.height(24.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        ToggleRow("Colour words by frequency", "Less common words appear in blue and rare words in purple. Automatic lookup favours common words.",
            settings.frequencyColours, settings::updateFrequencyColours)
        if (settings.ankiEnabled) {
            Divider()
            ToggleRow("Highlight words with Anki", "Dim words you know and look up unfamiliar words first.",
                settings.highlightWithAnki, settings::updateHighlightWithAnki)
            Divider()
            ToggleRow("Show known word percentage", "See how much of each episode’s vocabulary you know in the library.",
                settings.showComprehension, settings::updateShowComprehension)
            if (settings.highlightWithAnki || settings.showComprehension) {
                Divider()
                SubtitleDeckRow(settings, inset = 0.dp)
                Divider()
                ToggleRow("Mature cards only", "Count a word as known when a card has a review interval of at least 21 days.",
                    settings.matureOnly, settings::updateMatureOnly)
            }
        }
    }
}

@Composable
private fun ColumnScope.BrowserStep(onOpened: () -> Unit) {
    Eyebrow("Step 7 of 7 · Optional")
    Headline("Mizune in your browser")
    Spacer(Modifier.height(10.dp))
    Body(
        "The browser extension brings lookups and Anki cards to Netflix and YouTube. With this app " +
            "on the same computer, it uses the same dictionaries, Anki settings and keys.",
    )
    Spacer(Modifier.height(24.dp))
    val scheme = MaterialTheme.colorScheme
    val firefoxInReview = rememberFirefoxInReview()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceVariant)) {
        listOf(
            Triple("Chrome", "And Edge, Brave and other browsers built on Chromium.", BrowserHost.CHROME_STORE),
            // until Firefox Add-ons lists it, nothing to get there
            Triple("Firefox", if (firefoxInReview) "Waiting for Mozilla's review." else "Firefox 128 or newer.", BrowserHost.FIREFOX_STORE.takeUnless { firefoxInReview }),
        ).forEachIndexed { i, (name, detail, store) ->
            if (i > 0) Divider()
            val open = store?.let {
                {
                    openInBrowser(it)
                    onOpened()
                }
            }
            DictionaryRow(name = name, detail = detail, badge = null, onClick = open) {
                if (open != null) Text("Get it ↗", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                else Text("In review", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        "It's free, like the app. You can get it any time from mizune.app.",
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ColumnScope.DoneStep(app: DesktopApp) {
    val installs by app.catalogInstalls.collectAsState()
    val setup by app.setupStatus.collectAsState()
    val busy = setup != null || installs.values.any { it !is DesktopApp.CatalogInstall.Done && it !is DesktopApp.CatalogInstall.Failed }
    Mascot(150.dp)
    Spacer(Modifier.height(18.dp))
    Eyebrow("準備完了")
    Headline("You're all set!")
    Spacer(Modifier.height(12.dp))
    Body(
        "Thank you for giving Mizune a go. It's young and growing quickly, and new versions " +
            "arrive on their own, with a note on what's new." +
            if (busy) " Your dictionaries are still settling in; they'll be ready in a minute." else "",
    )
    Spacer(Modifier.height(24.dp))
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceVariant).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Tip(listOf("Space"), "Play and pause")
        Tip(listOf("↑", "↓"), "The previous or next line")
        Tip(listOf("A"), "Turn the word you looked up into an Anki card")
    }
    Spacer(Modifier.height(12.dp))
    // the counts start once this is done, so turning them off here means none are sent
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceVariant).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Send anonymous usage counts", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(USAGE_STATS_DETAIL, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Toggle(app.settings.usageStats, app.settings::updateUsageStats)
    }
    Spacer(Modifier.height(16.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Found a bug, or wish it did something? ", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        TextAction(
            "Tell us on GitHub ↗",
            onClick = { openInBrowser(Updates.ISSUES_PAGE) },
            color = scheme.primary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ---- pieces ----

@Composable
private fun StepDots(step: OnboardingStep) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OnboardingStep.entries.forEach {
            val current = it == step
            val width by animateDpAsState(if (current) 22.dp else 7.dp, label = "dot")
            Box(
                Modifier.size(width, 7.dp).clip(CircleShape)
                    .background(if (it.ordinal <= step.ordinal) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.22f)),
            )
        }
    }
}

@Composable
private fun Footer(onBack: () -> Unit, next: String, onNext: () -> Unit) {
    Row(
        Modifier.widthIn(max = 580.dp).fillMaxWidth().padding(horizontal = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextAction("‹  Back", onClick = onBack)
        Spacer(Modifier.weight(1f))
        Button(onClick = onNext, shape = RoundedCornerShape(10.dp), elevation = null) {
            Text(next, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

@Composable
private fun BigButton(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, shape = RoundedCornerShape(12.dp), elevation = null) {
        Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

/** The app's own girl, bobbing gently. */
@Composable
private fun Mascot(size: androidx.compose.ui.unit.Dp) {
    val bob by rememberInfiniteTransition(label = "bob").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "bob",
    )
    AppIcon(size, Modifier.offset(y = (sin(bob * 2 * PI) * 5).dp))
}

/** A burst of paper confetti in the theme's colours, falling once. */
@Composable
private fun Confetti(modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val colors = listOf(scheme.primary, scheme.secondary, scheme.tertiary, scheme.primary.copy(alpha = 0.6f))
    val pieces = remember {
        val random = Random(7)
        List(90) {
            Piece(
                x = random.nextFloat(),
                delay = random.nextFloat() * 0.35f,
                drift = (random.nextFloat() - 0.5f) * 0.25f,
                spin = (random.nextFloat() - 0.5f) * 900f,
                color = it % 4,
                wide = random.nextBoolean(),
            )
        }
    }
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) { time.animateTo(1f, tween(2600, easing = LinearEasing)) }
    Canvas(modifier) {
        val t = time.value
        pieces.forEach { piece ->
            val local = ((t - piece.delay) / (1f - piece.delay)).coerceIn(0f, 1f)
            if (local <= 0f || local >= 1f) return@forEach
            val x = size.width * (piece.x + piece.drift * local)
            val y = size.height * (-0.1f + 1.15f * local * local)
            val alpha = if (local > 0.75f) (1f - local) / 0.25f else 1f
            val w = (if (piece.wide) 9f else 5f) * density
            val h = 6f * density
            rotate(piece.spin * local, Offset(x, y)) {
                drawRect(colors[piece.color].copy(alpha = alpha * colors[piece.color].alpha), Offset(x - w / 2, y - h / 2), Size(w, h))
            }
        }
    }
}

private class Piece(val x: Float, val delay: Float, val drift: Float, val spin: Float, val color: Int, val wide: Boolean)

@Composable
private fun Eyebrow(text: String) {
    Text(
        text.uppercase(),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.4.sp,
        color = MaterialTheme.colorScheme.primary,
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun Headline(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Body(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        lineHeight = 22.sp,
    )
}

@Composable
private fun DictionaryRow(
    name: String,
    detail: String,
    badge: String?,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .background(if (hovered && onClick != null) scheme.onSurface.copy(alpha = 0.03f) else Color.Transparent)
            .then(
                if (onClick != null) Modifier.hoverable(interaction).clickable(interaction, indication = null, onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
                else Modifier,
            )
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (badge != null) {
                    Text(
                        badge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.primary,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(scheme.primary.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** A choice as a tile: [title], with a quieter [detail] under it; outlined while [selected]. */
@Composable
private fun LanguageTile(title: String, detail: String?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.height(54.dp)
            .clip(shape)
            .background(
                when {
                    selected -> scheme.primary.copy(alpha = 0.12f)
                    hovered -> scheme.onSurface.copy(alpha = 0.04f).compositeOver(scheme.surfaceVariant)
                    else -> scheme.surfaceVariant
                },
            )
            .border(1.5.dp, if (selected) scheme.primary else Color.Transparent, shape)
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (selected) scheme.primary else scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(MaterialTheme.colorScheme.hairline))
}

@Composable
private fun Status(text: String, done: Boolean) {
    Text(
        (if (done) "✓  " else "") + text,
        style = MaterialTheme.typography.bodySmall,
        color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 200.dp),
    )
}

@Composable
private fun InstallStatus(state: DesktopApp.CatalogInstall) {
    when (state) {
        DesktopApp.CatalogInstall.Queued -> Status("Waiting its turn…", done = false)
        is DesktopApp.CatalogInstall.Downloading -> Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Downloading", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(
                progress = { state.fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                drawStopIndicator = {},
            )
        }
        is DesktopApp.CatalogInstall.Importing -> Status("Setting up… ${"%,d".format(state.terms)}", done = false)
        DesktopApp.CatalogInstall.Done -> Status("Installed", done = true)
        is DesktopApp.CatalogInstall.Failed -> Text(
            "Couldn't download",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun Tip(keys: List<String>, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.width(60.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) { keys.forEach { Keycap(it) } }
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A folder, outlined until one's chosen. */
@Composable
private fun FolderIcon(color: Color, filled: Boolean) {
    Canvas(Modifier.size(46.dp, 38.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 2.4f * density
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, h * 0.18f)
            quadraticTo(0f, 0f, w * 0.08f, 0f)
            lineTo(w * 0.36f, 0f)
            lineTo(w * 0.46f, h * 0.14f)
            lineTo(w * 0.92f, h * 0.14f)
            quadraticTo(w, h * 0.14f, w, h * 0.28f)
            lineTo(w, h * 0.88f)
            quadraticTo(w, h, w * 0.92f, h)
            lineTo(w * 0.08f, h)
            quadraticTo(0f, h, 0f, h * 0.88f)
            close()
        }
        if (filled) drawPath(path, color.copy(alpha = 0.18f))
        drawPath(path, color, style = Stroke(stroke, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        drawLine(color, Offset(0f, h * 0.3f), Offset(w, h * 0.3f), stroke)
    }
}

private fun Modifier.dashedBorder(color: Color): Modifier = drawBehind {
    if (color.alpha == 0f) return@drawBehind
    drawRoundRect(
        color,
        cornerRadius = CornerRadius(16.dp.toPx()),
        style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))),
    )
}

private fun countVideos(folder: File): Int =
    folder.walkTopDown().maxDepth(4).filter { it.isFile && isVideoName(it.name) }.take(MAX_COUNT).count()

private const val MAX_COUNT = 999
private const val ANKICONNECT_CODE = "2055492159"
private const val ANKI_PAGE = "https://apps.ankiweb.net"
