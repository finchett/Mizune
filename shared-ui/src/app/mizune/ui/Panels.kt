package app.mizune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.mizune.dictionary.Definition
import app.mizune.dictionary.TermEntry

data class SubtitleSpan(val start: Int, val end: Int, val colour: Color)

/**
 * Text where tapping a character reports its index and dragging selects a range.
 * A long press reports hold start/end instead. With [autoSize], shrinks to fit its bounds.
 * [onHover], for a mouse, reports the character under the pointer as it changes (null off them).
 */
@Composable
fun TappableText(
    text: String,
    highlight: IntRange?,
    style: TextStyle,
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
    autoSize: TextAutoSize? = null,
    onHold: ((Boolean) -> Unit)? = null,
    onSelect: ((start: Int, end: Int) -> Unit)? = null,
    onTapOutside: (() -> Unit)? = null,
    onHover: ((Int?) -> Unit)? = null,
    /** The pill behind [highlight], if not the usual. */
    highlightColor: Color? = null,
    /**
     * Where the word holding a character starts, if it's known: the half of a space nearer the word
     * before it looks that word up from its start, not from its last character.
     */
    wordStart: ((Int) -> Int?)? = null,
    /** A fainter pill, under [highlight]'s, as behind the word under the pointer; [hintAlpha] fades it. */
    hint: IntRange? = null,
    hintColor: Color = Color.Transparent,
    hintAlpha: Float = 1f,
    wordStyles: List<SubtitleSpan> = emptyList(),
    snapSpaces: Boolean = true,
) {
    val hover by rememberUpdatedState(onHover)
    val tap by rememberUpdatedState(onTap)
    val startOf by rememberUpdatedState(wordStart)
    val snap by rememberUpdatedState(snapSpaces)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var selection by remember(text) { mutableStateOf<IntRange?>(null) }
    var holding by remember { mutableStateOf(false) }
    val shown = selection ?: highlight
    val selecting = selection != null
    val validRange = shown?.takeIf { !it.isEmpty() && it.first >= 0 && it.last < text.length }
    val annotated = remember(text, validRange, style.color, wordStyles) {
        buildAnnotatedString {
            append(text)
            for (span in wordStyles) addStyle(SpanStyle(color = span.colour), span.start, span.end)
            if (validRange != null && wordStyles.isEmpty()) addStyle(SpanStyle(color = style.color), validRange.first, validRange.last + 1)
        }
    }
    val pillColor = if (selecting) {
        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)
    } else {
        highlightColor ?: if (wordStyles.isEmpty()) MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    }
    BasicText(
        text = annotated,
        style = style,
        onTextLayout = { layout = it },
        autoSize = autoSize,
        modifier = modifier
            .drawBehind {
                val l = layout ?: return@drawBehind
                val hinted = hint?.takeIf { !it.isEmpty() && it.first >= 0 && it.last < text.length && hintAlpha > 0f }
                val main = validRange?.let { pills(l, it) }.orEmpty()
                // the two side by side meet halfway between their words rather than overlapping
                val (faint, kept) = apart(hinted?.let { pills(l, it) }.orEmpty(), main, 2.dp.toPx())
                faint.forEach { drawPill(it, hintColor.copy(alpha = hintColor.alpha * hintAlpha)) }
                kept.forEach { drawPill(it, pillColor) }
            }
            .pointerInput(text, onHold) {
                detectTapGestures(
                    onPress = {
                        tryAwaitRelease()
                        if (holding) {
                            holding = false
                            onHold?.invoke(false)
                        }
                    },
                    onLongPress = onHold?.let { hold -> { holding = true; hold(true) } },
                    onTap = { position ->
                        val index = layout?.let { characterAt(it, position, text.length, startOf, snap) }
                        if (index != null) tap(index) else onTapOutside?.invoke()
                    },
                )
            }
            .pointerInput(text, onHover != null) {
                if (hover == null) return@pointerInput
                awaitPointerEventScope {
                    var last: Int? = null
                    while (true) {
                        val event = awaitPointerEvent()
                        val index = when (event.type) {
                            PointerEventType.Exit -> null
                            PointerEventType.Enter, PointerEventType.Move ->
                                layout?.let { characterAt(it, event.changes.first().position, text.length, startOf, snap) }
                            else -> continue
                        }
                        if (index != last) {
                            last = index
                            hover?.invoke(index)
                        }
                    }
                }
            }
            .pointerInput(text, onSelect) {
                if (onSelect == null) return@pointerInput
                // horizontal only: vertical drags belong to the panel (swipe up replays the line)
                var anchor = -1
                detectHorizontalDragGestures(
                    onDragStart = { position ->
                        anchor = if (holding) -1 else layout?.let { characterAt(it, position, text.length, startOf, snap) } ?: -1
                        if (anchor >= 0) selection = anchor..anchor
                    },
                    onHorizontalDrag = { change, _ ->
                        val l = layout
                        if (anchor >= 0 && l != null) {
                            change.consume()
                            val index = l.getOffsetForPosition(change.position).coerceIn(0, text.length - 1)
                            selection = minOf(anchor, index)..maxOf(anchor, index)
                        }
                    },
                    onDragEnd = {
                        selection?.let { onSelect(it.first, it.last + 1) }
                        selection = null
                    },
                    onDragCancel = { selection = null },
                )
            },
    )
}

/** Where the rounded pills behind [range] go, one per visual line it spans. */
private fun DrawScope.pills(layout: TextLayoutResult, range: IntRange): List<Rect> {
    val padX = 5.dp.toPx()
    val padY = 1.dp.toPx()
    return range.groupBy { layout.getLineForOffset(it) }.map { (line, offsets) ->
        val boxes = offsets.map { layout.getBoundingBox(it) }
        Rect(boxes.minOf { it.left } - padX, layout.getLineTop(line) + padY, boxes.maxOf { it.right } + padX, layout.getLineBottom(line) - padY)
    }
}

/**
 * [a] and [b] kept from overlapping: where pills of each share a row and run into each other,
 * both end halfway between, [gap] apart.
 */
private fun apart(a: List<Rect>, b: List<Rect>, gap: Float): Pair<List<Rect>, List<Rect>> {
    val left = a.toMutableList()
    val right = b.toMutableList()
    for (i in left.indices) for (j in right.indices) {
        val p = left[i]
        val q = right[j]
        if (p.top != q.top || p.left >= q.right || q.left >= p.right) continue
        if (p.center.x <= q.center.x) {
            val mid = (p.right + q.left) / 2
            left[i] = p.copy(right = mid - gap / 2)
            right[j] = q.copy(left = mid + gap / 2)
        } else {
            val mid = (q.right + p.left) / 2
            right[j] = q.copy(right = mid - gap / 2)
            left[i] = p.copy(left = mid + gap / 2)
        }
    }
    return left to right
}

private fun DrawScope.drawPill(pill: Rect, color: Color) {
    drawRoundRect(color, topLeft = pill.topLeft, size = pill.size, cornerRadius = CornerRadius(8.dp.toPx()))
}

internal fun characterAt(
    layout: TextLayoutResult,
    position: Offset,
    length: Int,
    wordStart: ((Int) -> Int?)? = null,
    snapSpaces: Boolean = true,
): Int? {
    if (length == 0) return null
    val line = layout.getLineForVerticalPosition(position.y)
    if (position.x < layout.getLineLeft(line) - 8 || position.x > layout.getLineRight(line) + 8) return null
    val offset = layout.getOffsetForPosition(position).coerceIn(0, length - 1)
    // getOffsetForPosition returns the nearest caret, and the character tapped may be on either side
    // of it: the previous one is to the left in Japanese but to the right in Arabic or Hebrew
    val index = listOf(offset, offset - 1, offset + 1).firstOrNull { index ->
        index in 0 until length && layout.getBoundingBox(index).let { position.x >= it.left && position.x <= it.right }
    } ?: offset
    if (!snapSpaces) return index.takeIf {
        !layout.layoutInput.text[it].isWhitespace() && layout.getBoundingBox(it).contains(position)
    }
    return besideSpace(layout, position, index, wordStart)
}

/**
 * A space between words belongs half to each: on one, the word on the nearer side of it in the same
 * row (the one before from its start, where [wordStart] knows it), so the pointer never falls
 * between two words onto nothing.
 */
private fun besideSpace(layout: TextLayoutResult, position: Offset, index: Int, wordStart: ((Int) -> Int?)?): Int {
    val text = layout.layoutInput.text
    if (!text[index].isWhitespace()) return index
    val row = layout.getLineForOffset(index)
    fun nearest(step: Int): Int? {
        var k = index + step
        while (k in text.indices && text[k].isWhitespace()) k += step
        return k.takeIf { it in text.indices && layout.getLineForOffset(it) == row }
    }
    val before = nearest(-1)
    val after = nearest(1)
    if (before == null || after == null) return before ?: after ?: index
    // either way round, for right-to-left text too
    fun away(k: Int) = layout.getBoundingBox(k).let { maxOf(it.left - position.x, position.x - it.right, 0f) }
    return if (away(before) <= away(after)) wordStart?.invoke(before) ?: before else after
}

@Composable
fun DictionaryPanel(
    lookup: ActiveLookup,
    hasDictionaries: Boolean,
    setupStatus: String?,
    noDictionariesMessage: String =
        tr("No dictionaries yet. Import a Yomitan dictionary (e.g. Jitendex) under Dictionaries & settings."),
    nothingFoundMessage: String = tr("Nothing to look up here. Tap or drag across a word to try another spot."),
    listState: LazyListState? = null,
    /** Drawn at the end of each entry's headword, e.g. a button that makes a card of it. */
    entryAction: (@Composable (TermEntry) -> Unit)? = null,
) {
    val colors = GlossaryColors(
        tag = MaterialTheme.colorScheme.secondary,
        muted = MaterialTheme.colorScheme.onSurfaceVariant,
        link = MaterialTheme.colorScheme.primary,
    )
    Column(Modifier.fillMaxSize()) {
        val result = lookup.result
        when {
            !hasDictionaries && setupStatus != null -> Message(tr("{0}\nThis only happens once.", setupStatus))
            !hasDictionaries -> Message(noDictionariesMessage)
            // nothing while a lookup runs: it finishes in milliseconds and a spinner just flickers
            result == null -> Unit
            result.entries.isEmpty() -> Message(nothingFoundMessage)
            else -> {
                val state = listState ?: rememberLazyListState()
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize(), state = state) {
                        itemsIndexed(result.entries) { _, entry ->
                            TermCard(entry, colors, entryAction)
                            HorizontalDivider()
                        }
                    }
                    Scrollbar(state)
                }
            }
        }
    }
}

/** Every one of [entries] in full, one under another, for a column that scrolls on its own. */
@Composable
fun DictionaryEntries(entries: List<TermEntry>, entryAction: (@Composable (TermEntry) -> Unit)? = null) {
    val colors = GlossaryColors(
        tag = MaterialTheme.colorScheme.secondary,
        muted = MaterialTheme.colorScheme.onSurfaceVariant,
        link = MaterialTheme.colorScheme.primary,
    )
    Column(Modifier.fillMaxWidth()) {
        entries.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider()
            TermCard(entry, colors, entryAction)
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val TERM_PADDING = 12.dp

@Composable
private fun TermCard(entry: TermEntry, colors: GlossaryColors, action: (@Composable (TermEntry) -> Unit)?) {
    // room for the scrollbar, while there is one, beside the text but not the dividers
    Column(Modifier.fillMaxWidth().padding(TERM_PADDING).padding(end = scrollbarGutter(TERM_PADDING)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                if (entry.reading != entry.expression) {
                    Text(entry.reading, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                }
                Text(entry.expression, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            action?.invoke(entry)
        }
        if (entry.reasons.isNotEmpty() || entry.frequencies.isNotEmpty() || entry.pitchPositions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entry.reasons.isNotEmpty()) {
                    Text(
                        "« " + entry.reasons.joinToString(" « ") { tr(it) },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                entry.frequencies.forEach { Chip("${it.dictionaryTitle} ${it.display}", MaterialTheme.colorScheme.tertiary) }
                if (entry.pitchPositions.isNotEmpty()) {
                    Chip(tr("pitch ") + entry.pitchPositions.joinToString(" ") { "[$it]" }, MaterialTheme.colorScheme.primary)
                }
            }
        }
        // one heading per dictionary; some dictionaries (e.g. JMdict) store each sense as its own row
        entry.definitions.groupBy { it.dictionaryTitle }.forEach { (title, definitions) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // word-level tags (⭐, news, ichi…) repeat on every sense row, so show them once
                val wordTags = definitions.flatMap { it.termTags.split(' ') }.filter { it.isNotBlank() }.distinct()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Chip(title, MaterialTheme.colorScheme.primary)
                    wordTags.forEach { Chip(it, MaterialTheme.colorScheme.tertiary) }
                }
                val senses = definitions.filter { !it.isFormsList() }
                val forms = definitions.filter { it.isFormsList() }
                senses.forEachIndexed { index, definition ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (senses.size > 1) {
                            Text(
                                "${index + 1}",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.width(18.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            val tags = definition.tagList()
                            if (tags.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    tags.forEach { Chip(it, MaterialTheme.colorScheme.secondary) }
                                }
                            }
                            val rendered = remember(definition.glossaryJson, colors) { Glossary.render(definition.glossaryJson, colors) }
                            Text(rendered, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                forms.forEach { definition ->
                    val rendered = remember(definition.glossaryJson, colors) { Glossary.render(definition.glossaryJson, colors) }
                    Text(
                        tr("Other forms: ") + rendered.text.lines().joinToString("、") { it.substringAfter(". ").trim() },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.padding(2.dp))
    }
}

/** Sense-level tags, without the sense numbers some dictionaries store as tags. */
private fun Definition.tagList(): List<String> =
    definitionTags.split(' ').filter { it.isNotBlank() && it.toIntOrNull() == null }.distinct()

/** rikaitan-import JMdict adds a separate "forms" row listing alternative spellings. */
private fun Definition.isFormsList(): Boolean = "forms" in definitionTags.split(' ')

@Composable
private fun Chip(text: String, color: Color) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
