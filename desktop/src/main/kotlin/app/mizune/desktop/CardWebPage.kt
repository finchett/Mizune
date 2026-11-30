package app.mizune.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.LocalAwtWindow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

// A card drawn by the system's own web engine, as Anki's reviewer draws it: the side's HTML in a
// page of its own, with the note type's CSS, Anki's reviewer around it, and the files it names
// (stylesheets it imports, fonts, pictures) copied out of Anki's media folder next to it.
// The engines are in CardWebView.kt; where there's none, CardView.kt draws the card.

internal object CardWebPage {
    /** Whether this system has a web engine for cards. */
    val available: Boolean get() = CardWebView.available

    /** The sample's picture, as a file the page can show. */
    private const val PICTURE = "mizune-sample.png"

    // the files copied since the app started, which aren't asked for again
    private val copied = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Copies into [folder] what [css] and [sides] name from Anki's media folder, by way of [media]
     * (a file's bytes, or null if Anki hasn't one), and the sample's picture, saying how far it's
     * got (0 to 1) as it goes. A file copied once isn't asked for again until the app's next run.
     */
    fun gather(folder: File, css: String, sides: List<String>, media: (String) -> ByteArray?, progress: (Float) -> Unit = {}) {
        folder.mkdirs()
        val seen = HashSet<String>()
        val wanted = HashSet<String>()
        fun want(names: List<String>) = names.filterTo(wanted) { it != SAMPLE_IMAGE && it != SAMPLE_AUDIO }
        want(names(css, CSS_NAMES))
        sides.forEach { want(names(it, HTML_NAMES)); want(names(it, CSS_NAMES)) }
        fun fetch(name: String): ByteArray? {
            if (name == SAMPLE_IMAGE || name == SAMPLE_AUDIO || !seen.add(name)) return null
            val file = File(folder, name)
            val bytes = if (name in copied && file.isFile) runCatching { file.readBytes() }.getOrNull() else media(name)?.also { bytes ->
                runCatching { file.writeBytes(bytes) }.onSuccess { copied += name }
            }
            progress(seen.size.toFloat() / wanted.size.coerceAtLeast(1))
            return bytes
        }
        // what a stylesheet imports can import more, and name fonts of its own
        fun sheet(text: String, depth: Int) {
            for (name in names(text, CSS_NAMES)) {
                val bytes = fetch(name) ?: continue
                if (name.endsWith(".css", ignoreCase = true) && depth < 4) {
                    val inner = bytes.decodeToString()
                    want(names(inner, CSS_NAMES))
                    sheet(inner, depth + 1)
                }
            }
        }
        sheet(css, 0)
        sides.forEach { html -> names(html, HTML_NAMES).forEach(::fetch); names(html, CSS_NAMES).forEach(::fetch) }
        val picture = File(folder, PICTURE)
        if (!picture.exists()) runCatching { picture.writeBytes(samplePicture()) }
    }

    /** Files named relative to the page, not on the web or inline. */
    private fun names(text: String, pattern: Regex) = pattern.findAll(text).map { it.groupValues.drop(1).first { g -> g.isNotEmpty() }.trim() }
        .filter { it.isNotEmpty() && "://" !in it && !it.startsWith("data:") && !it.startsWith("/") && !it.startsWith("#") }
        .map { it.substringBefore('?').substringBefore('#') }.distinct().toList()

    private val CSS_NAMES = Regex("""url\(\s*["']?([^"')]*)["']?\s*\)|@import\s+["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val HTML_NAMES = Regex("""\ssrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)

    /** The summer scene, still, as the sample's picture. */
    private fun samplePicture(): ByteArray {
        val bitmap = ImageBitmap(640, 360)
        val size = Size(640f, 360f)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bitmap), size) {
            coverWithScene(0f, androidx.compose.ui.geometry.Offset.Zero, size)
        }
        return Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    /**
     * A side of a card as a page of its own, as Anki's reviewer has it: `<body class="card card1">`
     * and `<div id="qa">` round it, the note type's CSS and Anki's own, and a script telling
     * [CardWebView] how tall it is. For an engine that can't fade the card itself, [cover] is the
     * colour around it, as CSS, which the page fades from and back to.
     */
    fun page(side: String, css: String, dark: Boolean, cover: String? = null): String {
        val html = side
            .replace("<mz-replay></mz-replay>", REPLAY)
            .replace(Regex("""(\ssrc\s*=\s*["']?)${Regex.escape(SAMPLE_IMAGE)}"""), "$1$PICTURE")
        val night = if (dark) " nightMode night_mode" else ""
        return """<!doctype html>
<html class="mac${if (dark) " night-mode" else ""}"><head><meta charset="utf-8">
<style>$REVIEWER_CSS$ANKI_CSS</style>
<style>$css</style>
<script>var onUpdateHook = [], onShownHook = []; var ankiPlatform = "desktop"; function pycmd() {}</script>
</head><body class="card card1$night"><div id="qa">$html</div>
<script>$REPORT</script>${cover?.let { "\n<script>${COVER.replace("COLOUR", it)}</script>" }.orEmpty()}
</body></html>
"""
    }

    // Anki's replay button, which the sample's sound becomes
    private const val REPLAY = """<a class="replay-button soundLink" href="#" onclick="return false;" draggable="false"><svg class="playImage" viewBox="0 0 64 64" version="1.1"><circle cx="32" cy="32" r="29"></circle><path d="M56.502,32.301l-37.502,20.101l0.329,-40.804l37.173,20.703Z"></path></svg></a>"""

    // what Anki's reviewer adds to a card's look, beyond what CardHtml.kt's REVIEWER_CSS has
    private const val ANKI_CSS = """
body { overflow-wrap: break-word; }
html, body { overflow: hidden; }
.replay-button { text-decoration: none; display: inline-flex; vertical-align: middle; margin: 3px; }
.replay-button svg { width: 40px; height: 40px; }
.replay-button svg circle { fill: #fff; stroke: #414141; stroke-width: 2px; }
.replay-button svg path { fill: #414141; }
.nightMode .replay-button svg circle { fill: #3b3b3b; stroke: #a0a0a0; }
.nightMode .replay-button svg path { fill: #e0e0e0; }
"""

    // runs Anki's hooks, keeps links from leaving the card, and says how tall the page is whenever that changes
    private const val REPORT = """(function () {
  for (const hook of onUpdateHook) { try { hook(); } catch (e) {} }
  for (const hook of onShownHook) { try { hook(); } catch (e) {} }
  document.addEventListener("click", (e) => {
    const a = e.target.closest && e.target.closest("a[href]");
    if (a && !a.getAttribute("href").startsWith("#")) e.preventDefault();
  }, true);
  document.addEventListener("contextmenu", (e) => e.preventDefault());
  const post = (text) => window.chrome && chrome.webview ? chrome.webview.postMessage(text) : window.webkit.messageHandlers.mizune.postMessage(text);
  let last = -1, started = false;
  const report = () => {
    if (!started) return;
    const body = document.body, style = getComputedStyle(body);
    const height = Math.ceil(body.getBoundingClientRect().height + parseFloat(style.marginTop) + parseFloat(style.marginBottom));
    if (height !== last) { last = height; post(String(height)); }
  };
  new ResizeObserver(report).observe(document.body);
  // the first height once its pictures and fonts are in, so it's shown as it'll stay
  const loaded = new Promise((done) => window.addEventListener("load", done));
  Promise.all([loaded, document.fonts ? document.fonts.ready : null]).then(() => { started = true; report(); });
})();"""

    // over the card, the colour around it, faded out to show it ("show") and back ("hide"); and in
    // WebView2, which keeps the scroll wheel to itself, turns of it passed on as "w:deltaY:deltaMode:x:y",
    // for the pane to scroll
    private const val COVER = """(function () {
  const cover = document.createElement("div");
  cover.style.cssText = "position: fixed; inset: 0; z-index: 2147483647; pointer-events: none; opacity: 1; background: COLOUR;";
  document.documentElement.appendChild(cover);
  window.mizuneShow = (on) => {
    cover.style.transition = on ? "opacity 0.3s cubic-bezier(0.4, 0, 0.2, 1)" : "opacity 0.15s linear";
    cover.style.opacity = on ? "0" : "1";
  };
  if (!(window.chrome && chrome.webview)) return;
  chrome.webview.addEventListener("message", (e) => mizuneShow(e.data === "show"));
  document.addEventListener("wheel", (e) => {
    e.preventDefault();
    chrome.webview.postMessage("w:" + e.deltaY + ":" + e.deltaMode + ":" + e.clientX + ":" + e.clientY);
  }, { passive: false });
})();"""
}

/** How wide a card's laid out for the web engine, in CSS px: about as wide as Anki's reviewer on a desktop. */
internal const val CARD_WEB_WIDTH = 600f

/**
 * A side of a card, [page] in [folder], drawn by the system's web engine over where this is laid
 * out: [CARD_WEB_WIDTH] CSS px wide shown at [zoom], as tall as the card, and [cornerRadius] round,
 * on [behind], the colour around it.
 * [onHeight] hears how tall it is, in CSS px, once it's drawn and whenever that changes, and
 * [onUnavailable] that it can't be drawn at all.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun CardWebSide(
    page: File, folder: File, cornerRadius: Float, behind: Color, shown: Boolean, zoom: Float, modifier: Modifier = Modifier,
    onUnavailable: () -> Unit = {}, onHeight: (Double) -> Unit,
) {
    val density = LocalDensity.current
    var cssHeight by remember { mutableDoubleStateOf(120.0) }
    val heard by rememberUpdatedState(onHeight)
    val failed by rememberUpdatedState(onUnavailable)
    val window = LocalAwtWindow.current
    val view = remember(behind) { CardWebView.create(window, behind.toArgb(), CardWebView.Listener({ h -> cssHeight = h; heard(h) }, { failed() })) }
    DisposableEffect(view) { onDispose { view.close() } }
    LaunchedEffect(view, page) { view.load(page, folder) }
    LaunchedEffect(view, shown) { view.show(shown) }
    Box(
        modifier.width((CARD_WEB_WIDTH * zoom).dp).height((cssHeight * zoom).dp).onGloballyPositioned { c ->
            val d = density.density
            val at = c.positionInWindow()
            // inside the border drawn round it
            val card = CardWebView.Box(at.x / d + 1.0, at.y / d + 1.0, c.size.width / d - 2.0, c.size.height / d - 2.0)
            val seen = c.boundsInWindow()
            val left = maxOf(seen.left / d.toDouble(), card.x)
            val top = maxOf(seen.top / d.toDouble(), card.y)
            val right = minOf(seen.right / d.toDouble(), card.x + card.width)
            val bottom = minOf(seen.bottom / d.toDouble(), card.y + card.height)
            val visible = CardWebView.Box(left, top, (right - left).coerceAtLeast(0.0), (bottom - top).coerceAtLeast(0.0))
            view.place(card, visible, zoom.toDouble(), (cornerRadius - 1.0).coerceAtLeast(0.0))
        },
    )
}
