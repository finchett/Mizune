package app.mizune.desktop

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.io.File

/**
 * A card drawn by macOS's own web engine (WebKit's WKWebView), as Anki's reviewer on a Mac draws
 * it, scripts and all. AWT has no web view, so it's an AppKit view laid over the window where the
 * preview has room for it: a view that clips it to what's in sight, rounding its corners, and the
 * web view inside. Talks to AppKit through the Objective-C runtime, on the main thread, as
 * MacTrafficLights.kt does.
 */
internal class MacCardWebView(private val onHeight: (Double) -> Unit, private val onUnavailable: () -> Unit = {}) {
    // main thread only
    private var clip: Pointer? = null
    private var rounded: Pointer? = null
    private var web: Pointer? = null
    private var closed = false
    private var unavailable = false
    // whether the page has said how tall it is, the preview wants it shown, and it is
    private var drawn = false
    private var wanted = false
    private var showing = false

    /** Shows [page], a file in [folder], which it may read the rest of the card's files from. */
    fun load(page: File, folder: File) = onMain {
        val web = web() ?: return@onMain
        val url = send(cls("NSURL"), "fileURLWithPath:", nsString(page.path))
        val readable = msgSend.invokePointer(arrayOf(cls("NSURL"), sel("fileURLWithPath:isDirectory:"), nsString(folder.path), 1.toByte()))
        send(web, "loadFileURL:allowingReadAccessToURL:", url!!, readable)
    }

    /**
     * Lays the card over [card] in the window, in points from its top left, showing only what's in
     * [visible]; [zoom] is CSS px to points, and [radius] rounds the card's corners.
     */
    fun place(card: Box, visible: Box, zoom: Double, radius: Double) = onMain {
        val web = web() ?: return@onMain
        val clip = clip!!
        val rounded = rounded!!
        val parent = send(clip, "superview") ?: return@onMain
        val height = frame(parent).height
        val flipped = sendLong(parent, "isFlipped") and 0xFF != 0L
        // AppKit's y goes up from the bottom, unless the view's flipped
        fun y(top: Double, h: Double, within: Double) = if (flipped) top else within - top - h
        // out of sight it's clipped away rather than hidden: WebKit doesn't draw a hidden view, and
        // it's to be drawn, as big as it'll be shown, before it's faded in
        val seen = if (visible.width > 0 && visible.height > 0) visible else Box(card.x, card.y, 0.0, 0.0)
        sendVoid(clip, "setFrame:", rect(seen.x, y(seen.y, seen.height, height), seen.width, seen.height))
        sendVoid(rounded, "setFrame:", rect(card.x - seen.x, y(card.y - seen.y, card.height, seen.height), card.width, card.height))
        sendVoid(send(rounded, "layer"), "setCornerRadius:", radius)
        sendVoid(web, "setFrame:", rect(0.0, 0.0, card.width, card.height))
        if (msgSend.invokeDouble(arrayOf(web, sel("pageZoom"))) != zoom) sendVoid(web, "setPageZoom:", zoom)
        update()
    }

    /** Shows the card once the page has drawn it, fading it in, or hides it. */
    fun show(shown: Boolean) = onMain {
        wanted = shown
        update()
    }

    /**
     * Shows or hides the card as [drawn] and [wanted] say, fading in as the preview comes in and out
     * as it goes. Main thread only.
     */
    private fun update() {
        val clip = clip ?: return
        val show = drawn && wanted
        if (show != showing) {
            showing = show
            if (show) fade(clip, 1.0, 0.3) else fade(clip, 0.0, 0.15)
        }
    }

    private fun fade(view: Pointer, to: Double, seconds: Double) {
        val context = cls("NSAnimationContext")
        sendVoid(context, "beginGrouping")
        sendVoid(send(context, "currentContext"), "setDuration:", seconds)
        sendVoid(send(view, "animator"), "setAlphaValue:", to)
        sendVoid(context, "endGrouping")
    }

    fun close() = onMain {
        closed = true
        web?.let { web ->
            views.remove(web)
            sendVoid(send(send(web, "configuration"), "userContentController"), "removeScriptMessageHandlerForName:", nsString(HANDLER))
            sendVoid(web, "release")
        }
        clip?.let { sendVoid(it, "removeFromSuperview"); sendVoid(it, "release") }
        rounded?.let { sendVoid(it, "release") }
        web = null; clip = null; rounded = null
    }

    /** The web view, made the first time it's needed, over the app's window. Main thread only. */
    private fun web(): Pointer? {
        if (closed) return null
        web?.let { return it }
        // no window of the app's to lay it over (a test's drawing has none)
        val window = appWindow() ?: return null.also { if (!unavailable) { unavailable = true; onUnavailable() } }
        val content = send(window, "contentView") ?: return null
        val zero = rect(0.0, 0.0, 0.0, 0.0)
        fun layered(): Pointer {
            val view = msgSend.invokePointer(arrayOf(send(cls("NSView"), "alloc"), sel("initWithFrame:"), zero))
            sendVoid(view, "setWantsLayer:", 1.toByte())
            sendVoid(send(view, "layer"), "setMasksToBounds:", 1.toByte())
            return view
        }
        val clip = layered()
        val rounded = layered()
        val config = send(send(cls("WKWebViewConfiguration"), "alloc"), "init")!!
        sendVoid(send(config, "userContentController"), "addScriptMessageHandler:name:", handler, nsString(HANDLER))
        val web = msgSend.invokePointer(arrayOf(send(webClass, "alloc"), sel("initWithFrame:configuration:"), zero, config))
        sendVoid(config, "release")
        // the card's own background, or the preview's through it
        sendVoid(web, "setValue:forKey:", send(cls("NSNumber"), "numberWithBool:", 0.toByte())!!, nsString("drawsBackground"))
        sendVoid(rounded, "addSubview:", web)
        sendVoid(clip, "addSubview:", rounded)
        // unseen until the page has drawn the card ([update])
        sendVoid(clip, "setAlphaValue:", 0.0)
        sendVoid(content, "addSubview:", clip)
        this.clip = clip
        this.rounded = rounded
        this.web = web
        views[web] = this
        return web
    }

    /** A rectangle in points from the window's top left. */
    data class Box(val x: Double, val y: Double, val width: Double, val height: Double)

    companion object {
        /** The name the card's page reports its height under: `window.webkit.messageHandlers.mizune`. */
        const val HANDLER = "mizune"

        // by their web views; main thread only
        private val views = HashMap<Pointer, MacCardWebView>()

        /** Whether there's WebKit to draw cards with: on a Mac, always. */
        val available: Boolean by lazy {
            isMac && runCatching {
                NativeLibrary.getInstance("/System/Library/Frameworks/WebKit.framework/WebKit")
                objc.getFunction("objc_getClass").invokePointer(arrayOf("WKWebView")) != null
            }.getOrDefault(false)
        }

        private val objc by lazy { NativeLibrary.getInstance("objc") }
        private val msgSend by lazy { objc.getFunction("objc_msgSend") }
        private val msgSendStret by lazy { if (Platform.isARM()) msgSend else objc.getFunction("objc_msgSend_stret") }
        private val dispatch by lazy { Native.load("System", Dispatch::class.java) }
        private val mainQueue by lazy { NativeLibrary.getInstance("System").getGlobalVariableAddress("_dispatch_main_q") }

        @Suppress("FunctionName")
        private interface Dispatch : Library {
            fun dispatch_async_f(queue: Pointer, context: Pointer?, work: Work)
        }

        private fun interface Work : Callback {
            fun invoke(context: Pointer?)
        }

        private fun interface Received : Callback {
            fun invoke(self: Pointer?, cmd: Pointer?, controller: Pointer?, message: Pointer?)
        }

        // the page's height in CSS px, from its script; AppKit calls it on the main thread
        private val received = Received { _, _, _, message ->
            runCatching {
                val view = views[send(message, "webView") ?: return@runCatching] ?: return@runCatching
                val body = send(message, "body") ?: return@runCatching
                val text = msgSend.invokeString(arrayOf(body, sel("UTF8String")), false) ?: return@runCatching
                text.toDoubleOrNull()?.let { h ->
                    view.drawn = true
                    view.onHeight(h)
                }
            }
        }

        private fun interface Scrolled : Callback {
            fun invoke(self: Pointer?, cmd: Pointer?, event: Pointer?)
        }

        // the card's as tall as it is, so it has nothing to scroll: what's under it scrolls instead
        private val scrolled = Scrolled { self, _, event ->
            runCatching {
                val content = send(send(self, "window"), "contentView") ?: return@runCatching
                sendVoid(content, "scrollWheel:", event ?: return@runCatching)
            }
        }

        /** WKWebView, but passing the scroll wheel on to the window ([scrolled]). */
        private val webClass: Pointer by lazy {
            val type = objc.getFunction("objc_allocateClassPair").invokePointer(arrayOf(cls("WKWebView"), "MizuneCardWebView", 0L))
            objc.getFunction("class_addMethod").invokeInt(arrayOf(type, sel("scrollWheel:"), scrolled, "v@:@"))
            objc.getFunction("objc_registerClassPair").invokeVoid(arrayOf(type))
            type
        }

        /** The one object every card page reports to, a WKScriptMessageHandler whose method is [received]. */
        private val handler: Pointer by lazy {
            val type = objc.getFunction("objc_allocateClassPair").invokePointer(arrayOf(cls("NSObject"), "MizuneCardMessages", 0L))
            objc.getFunction("class_addMethod").invokeInt(arrayOf(type, sel("userContentController:didReceiveScriptMessage:"), received, "v@:@@"))
            objc.getFunction("objc_getProtocol").invokePointer(arrayOf("WKScriptMessageHandler"))?.let { protocol ->
                objc.getFunction("class_addProtocol").invokeInt(arrayOf(type, protocol))
            }
            objc.getFunction("objc_registerClassPair").invokeVoid(arrayOf(type))
            send(send(type, "alloc"), "init")!!
        }

        // callbacks must stay reachable until the main thread has run them
        private val pending = java.util.Collections.synchronizedSet(HashSet<Work>())

        private fun onMain(block: () -> Unit) {
            if (!available) return
            lateinit var work: Work
            work = Work {
                try { runCatching(block).exceptionOrNull()?.printStackTrace() } finally { pending.remove(work) }
            }
            pending.add(work)
            dispatch.dispatch_async_f(mainQueue, null, work)
        }

        /** The app's window: the key one if it's the app's, else the first of its windows on screen. */
        private fun appWindow(): Pointer? {
            val app = send(cls("NSApplication"), "sharedApplication")
            val awt = cls("AWTWindow_Normal")
            fun ours(w: Pointer?) = w != null && sendLong(w, "isKindOfClass:", awt) and 0xFF != 0L && sendLong(w, "isVisible") and 0xFF != 0L
            send(app, "keyWindow")?.takeIf(::ours)?.let { return it }
            val windows = send(app, "windows") ?: return null
            return (0 until sendLong(windows, "count")).asSequence().map { send(windows, "objectAtIndex:", it) }.firstOrNull(::ours)
        }

        @Structure.FieldOrder("x", "y", "width", "height")
        class Rect : Structure(), Structure.ByValue {
            @JvmField var x = 0.0
            @JvmField var y = 0.0
            @JvmField var width = 0.0
            @JvmField var height = 0.0
        }

        private fun rect(x: Double, y: Double, width: Double, height: Double) =
            Rect().apply { this.x = x; this.y = y; this.width = width; this.height = height }

        private fun frame(view: Pointer): Rect = msgSendStret.invoke(Rect::class.java, arrayOf(view, sel("frame"))) as Rect
        private fun cls(name: String): Pointer = objc.getFunction("objc_getClass").invokePointer(arrayOf(name))
        private fun sel(name: String): Pointer = objc.getFunction("sel_registerName").invokePointer(arrayOf(name))
        private fun nsString(value: String): Pointer = msgSend.invokePointer(arrayOf(cls("NSString"), sel("stringWithUTF8String:"), value))

        private fun send(receiver: Pointer?, selector: String, vararg args: Any): Pointer? {
            receiver ?: return null
            return msgSend.invokePointer(arrayOf(receiver, sel(selector), *args))
        }

        private fun sendLong(receiver: Pointer, selector: String, vararg args: Any): Long =
            msgSend.invokeLong(arrayOf(receiver, sel(selector), *args))

        private fun sendVoid(receiver: Pointer?, selector: String, vararg args: Any) {
            receiver ?: return
            msgSend.invoke(Void.TYPE, arrayOf(receiver, sel(selector), *args))
        }
    }
}
