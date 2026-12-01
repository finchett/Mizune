package app.mizune.desktop

import app.mizune.desktop.CardWebView.Box
import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import java.awt.Window
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

/**
 * A card drawn by Windows' own web engine, WebView2 (Edge's), as Anki's reviewer draws it, scripts
 * and all. It's a window over the one Compose draws the app into, beside it in the app's window,
 * clipped to what's in sight and rounded at the corners by its region, with WebView2's window
 * inside it. WebView2 is reached
 * through Microsoft's WebView2Loader.dll, packaged with the app, and its COM interfaces, called
 * from a thread of its own that has the message loop COM and WebView2 need.
 */
internal class WindowsCardWebView(
    private val window: Window?,
    private val behind: Int,
    private val listener: CardWebView.Listener,
) : CardWebView {
    // the card thread only
    private var host: Pointer? = null
    private var canvasHwnd: Pointer? = null
    private var controller: Pointer? = null
    private var web: Pointer? = null
    private var page: String? = null
    private var messages: Pointer? = null
    private val token = LongByReference()
    private var closed = false
    @Volatile private var failed = false
    // whether the page has said how tall it is, the preview wants it shown, and it is
    private var drawn = false
    private var wanted = false
    private var showing = false
    // whether its region lets it be seen: from when it's shown until it's faded
    private var seen = false
    // where the card's put, in the canvas window's pixels, and its zoom
    private var placed: Placed? = null
    private var zoom = 1.0
    // on the event thread: the window Compose draws into, and where it is in the window's content
    private var canvas: Pointer? = null
    private var canvasAt = java.awt.Point(0, 0)
    private var scale = 1.0
    // on the event thread: the card's box, for turning the page's wheel turns into the window's
    @Volatile private var card: Box? = null
    @Volatile private var cardZoom = 1.0

    private data class Placed(val host: Rect, val card: Rect, val radius: Int)

    override fun load(page: File, folder: File) {
        val url = page.toPath().toUri().toString()
        profile = File(folder.parentFile, "webview2")
        onThread {
            this.page = url
            drawn = false
            web?.call(NAVIGATE, WString(url))
        }
    }

    override fun place(card: Box, visible: Box, zoom: Double, radius: Double) {
        this.card = card
        cardZoom = zoom
        if (canvas == null && !failed) {
            val parent = window?.let(CardWebView::canvas)
            val hwnd = parent?.let { runCatching { Native.getComponentPointer(it) }.getOrNull() }
            if (parent == null || hwnd == null) {
                failed = true
                listener.onUnavailable()
                return
            }
            canvas = hwnd
            canvasAt = SwingUtilities.convertPoint(parent, 0, 0, (window as? javax.swing.RootPaneContainer)?.contentPane ?: parent)
            scale = parent.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        }
        val parent = canvas ?: return
        val s = scale
        fun px(v: Double) = (v * s).roundToInt()
        // in the canvas window's pixels, which Compose's window coordinates start at
        val seen = if (visible.width > 0 && visible.height > 0) visible else Box(card.x, card.y, 0.0, 0.0)
        val hostRect = Rect(px(seen.x), px(seen.y), px(seen.x + seen.width), px(seen.y + seen.height))
        val cardRect = Rect(
            px(card.x) - hostRect.left, px(card.y) - hostRect.top,
            px(card.x + card.width) - hostRect.left, px(card.y + card.height) - hostRect.top,
        )
        val at = Placed(hostRect, cardRect, px(radius))
        onThread {
            this.zoom = zoom
            if (host == null) create(parent) ?: return@onThread
            if (placed != at) {
                placed = at
                arrange()
            } else {
                // kept over Compose's window, which AWT may have put back on top
                host?.let { user32.SetWindowPos(it, HWND_TOP, 0, 0, 0, 0, SWP_NOACTIVATE or SWP_NOOWNERZORDER or SWP_NOMOVE or SWP_NOSIZE) }
            }
            controller?.call(PUT_ZOOM_FACTOR, zoom)
        }
    }

    override fun show(shown: Boolean) = onThread {
        wanted = shown
        update()
    }

    override fun close() = onThread {
        closed = true
        if (messages != null) web?.call(REMOVE_WEB_MESSAGE_RECEIVED, token.value)
        controller?.let { it.call(CLOSE); it.call(RELEASE) }
        web?.call(RELEASE)
        host?.let { user32.DestroyWindow(it) }
        controller = null; web = null; host = null
    }

    /** The window the card's in, and the web view in it once WebView2's made one. The card thread only. */
    private fun create(canvas: Pointer): Pointer? {
        if (closed) return null
        // beside Compose's window, over it, as Compose's own SwingPanel puts a heavyweight
        // component, which Direct3D's drawing leaves alone
        val parent = user32.GetParent(canvas) ?: return null.also { unavailable() }
        this.canvasHwnd = canvas
        // and Compose's window mustn't draw over the card's
        val style = user32.GetWindowLongPtrW(canvas, GWL_STYLE)
        if (Pointer.nativeValue(style) and WS_CLIPSIBLINGS == 0L) {
            user32.SetWindowLongPtrW(canvas, GWL_STYLE, Pointer(Pointer.nativeValue(style) or WS_CLIPSIBLINGS))
        }
        // a static control passes clicks on itself to the window under it, and there's never more of it than the card
        val host = user32.CreateWindowExW(
            0, WString("STATIC"), null, (WS_CHILD or WS_VISIBLE or WS_CLIPCHILDREN or WS_CLIPSIBLINGS).toInt(),
            0, 0, 0, 0, parent, null, kernel32.GetModuleHandleW(null), null,
        ) ?: return null.also { unavailable() }
        this.host = host
        environment({ env ->
            if (closed || env == null) {
                if (env == null) unavailable()
                return@environment
            }
            val done = handler(CONTROLLER_COMPLETED) { args -> controllerMade(args[1] as Int, args[2] as Pointer?) }
            val hr = env.call(CREATE_CONTROLLER, host, done)
            if (hr != 0) unavailable()
        })
        return host
    }

    private fun controllerMade(hr: Int, made: Pointer?) {
        if (closed || hr != 0 || made == null) {
            if (!closed) unavailable()
            return
        }
        made.call(ADD_REF)
        controller = made
        val out = PointerByReference()
        made.call(GET_CORE_WEBVIEW2, out)
        val web = out.value ?: return unavailable()
        this.web = web
        // as a card in a preview: no status bar, menus, zooming or browser keys
        val settings = PointerByReference()
        if (web.call(GET_SETTINGS, settings) == 0) settings.value?.let { s ->
            s.call(PUT_IS_STATUS_BAR_ENABLED, 0)
            s.call(PUT_ARE_DEFAULT_CONTEXT_MENUS_ENABLED, 0)
            s.call(PUT_IS_ZOOM_CONTROL_ENABLED, 0)
            s.call(PUT_ARE_DEV_TOOLS_ENABLED, 0)
            query(s, SETTINGS3)?.let { s3 -> s3.call(PUT_ARE_BROWSER_ACCELERATOR_KEYS_ENABLED, 0); s3.call(RELEASE) }
            s.call(RELEASE)
        }
        // what's around the card, until the page has drawn it
        query(made, CONTROLLER2)?.let { c2 ->
            c2.call(PUT_DEFAULT_BACKGROUND_COLOR, Color().apply {
                a = 0xFF.toByte(); r = (behind shr 16).toByte(); g = (behind shr 8).toByte(); b = behind.toByte()
            })
            c2.call(RELEASE)
        }
        // what the page says
        val messages = handler(MESSAGE_RECEIVED) { args ->
            val event = args[2] as Pointer? ?: return@handler
            val out = PointerByReference()
            if (event.call(TRY_GET_WEB_MESSAGE_AS_STRING, out) == 0) out.value?.let { text ->
                val message = text.getWideString(0)
                ole32.CoTaskMemFree(text)
                received(message)
            }
        }
        this.messages = messages
        web.call(ADD_WEB_MESSAGE_RECEIVED, messages, token)
        made.call(PUT_ZOOM_FACTOR, zoom)
        arrange()
        page?.let { web.call(NAVIGATE, WString(it)) }
    }

    /** Puts the card's window and the web view in it where [placed] says. The card thread only. */
    private fun arrange() {
        val host = host ?: return
        val at = placed ?: return
        val h = at.host
        // in the canvas's pixels, from where it is in its parent
        val origin = Memory(8).apply { setInt(0, 0); setInt(4, 0) }
        canvasHwnd?.let { user32.MapWindowPoints(it, user32.GetParent(host), origin, 1) }
        val dx = origin.getInt(0)
        val dy = origin.getInt(4)
        user32.SetWindowPos(host, HWND_TOP, h.left + dx, h.top + dy, h.right - h.left, h.bottom - h.top, SWP_NOACTIVATE or SWP_NOOWNERZORDER)
        val c = at.card
        // rounded as the card's frame is, or while it's not to be seen, nothing at all: it's never
        // hidden, as WebView2 draws nothing for a hidden window, so the card's drawn before it's
        // shown. The system owns the region once it's set.
        val region = if (seen) gdi32.CreateRoundRectRgn(c.left, c.top, c.right + 1, c.bottom + 1, at.radius * 2, at.radius * 2)
        else gdi32.CreateRectRgn(0, 0, 0, 0)
        user32.SetWindowRgn(host, region, 1)
        controller?.call(PUT_BOUNDS, Rect(c.left, c.top, c.right, c.bottom).byValue())
    }

    /** Shows or hides the card as [drawn] and [wanted] say; the page fades itself in and out. The card thread only. */
    private fun update() {
        val host = host ?: return
        val show = drawn && wanted
        if (show == showing) return
        showing = show
        if (show) {
            seen = true
            arrange()
            web?.call(POST_WEB_MESSAGE_AS_STRING, WString("show"))
        } else {
            web?.call(POST_WEB_MESSAGE_AS_STRING, WString("hide"))
            // and away once it's faded
            later.schedule({ onThread { if (!showing) { seen = false; arrange() } } }, 160, TimeUnit.MILLISECONDS)
        }
    }

    private fun unavailable() {
        if (failed) return
        failed = true
        SwingUtilities.invokeLater { listener.onUnavailable() }
    }

    /** What the page says: its height in CSS px, or a turn of the wheel ("w:dy:mode:x:y"). The card thread. */
    private fun received(text: String) {
        if (text.startsWith("w:")) {
            val (dy, mode, x, y) = text.removePrefix("w:").split(':').map { it.toDoubleOrNull() ?: return }
            val card = card ?: return
            val w = window ?: return
            val zoom = cardZoom
            // Chromium gives a notch of the wheel as 100 CSS px at the page's zoom, or as 3 lines
            val notches = if (mode == 1.0) dy / 3 else dy * zoom / 100
            CardWebView.wheel(w, canvasAt.x + card.x + x * zoom, canvasAt.y + card.y + y * zoom, notches)
            return
        }
        val h = text.toDoubleOrNull() ?: return
        drawn = true
        update()
        SwingUtilities.invokeLater { listener.onHeight(h) }
    }

    @Structure.FieldOrder("left", "top", "right", "bottom")
    open class Rect(@JvmField var left: Int = 0, @JvmField var top: Int = 0, @JvmField var right: Int = 0, @JvmField var bottom: Int = 0) : Structure() {
        class ByValue(left: Int, top: Int, right: Int, bottom: Int) : Rect(left, top, right, bottom), Structure.ByValue
        fun byValue() = ByValue(left, top, right, bottom)
        override fun equals(other: Any?) = other is Rect && other.left == left && other.top == top && other.right == right && other.bottom == bottom
        override fun hashCode() = ((left * 31 + top) * 31 + right) * 31 + bottom
    }

    @Structure.FieldOrder("a", "r", "g", "b")
    class Color : Structure(), Structure.ByValue {
        @JvmField var a: Byte = 0
        @JvmField var r: Byte = 0
        @JvmField var g: Byte = 0
        @JvmField var b: Byte = 0
    }

    companion object {
        /** Whether there's WebView2 to draw cards with: its loader, packaged with the app, and Edge's runtime, which Windows 11 has. */
        val available: Boolean by lazy {
            isWindows && runCatching {
                val version = PointerByReference()
                loader.GetAvailableCoreWebView2BrowserVersionString(null, version) == 0 && version.value != null
            }.getOrDefault(false)
        }

        @Suppress("FunctionName")
        private interface Loader : Library {
            fun GetAvailableCoreWebView2BrowserVersionString(folder: WString?, version: PointerByReference): Int
            fun CreateCoreWebView2EnvironmentWithOptions(folder: WString?, userData: WString?, options: Pointer?, handler: Pointer): Int
        }

        @Suppress("FunctionName")
        private interface User32 : Library {
            fun CreateWindowExW(
                exStyle: Int, className: WString, name: WString?, style: Int, x: Int, y: Int, width: Int, height: Int,
                parent: Pointer?, menu: Pointer?, instance: Pointer?, param: Pointer?,
            ): Pointer?
            fun DestroyWindow(hwnd: Pointer): Boolean
            fun GetParent(hwnd: Pointer): Pointer?
            fun MapWindowPoints(from: Pointer, to: Pointer?, points: Pointer, count: Int): Int
            fun SetWindowPos(hwnd: Pointer, after: Pointer?, x: Int, y: Int, width: Int, height: Int, flags: Int): Boolean
            fun SetWindowRgn(hwnd: Pointer, region: Pointer?, redraw: Int): Int
            fun GetWindowLongPtrW(hwnd: Pointer, index: Int): Pointer
            fun SetWindowLongPtrW(hwnd: Pointer, index: Int, value: Pointer): Pointer
            fun GetMessageW(msg: Pointer, hwnd: Pointer?, min: Int, max: Int): Int
            fun PeekMessageW(msg: Pointer, hwnd: Pointer?, min: Int, max: Int, remove: Int): Boolean
            fun TranslateMessage(msg: Pointer): Boolean
            fun DispatchMessageW(msg: Pointer): Pointer?
            fun PostThreadMessageW(thread: Int, message: Int, w: Pointer?, l: Pointer?): Boolean
        }

        @Suppress("FunctionName")
        private interface Kernel32 : Library {
            fun GetCurrentThreadId(): Int
            fun GetModuleHandleW(name: WString?): Pointer?
        }

        @Suppress("FunctionName")
        private interface Gdi32 : Library {
            fun CreateRoundRectRgn(left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int): Pointer?
            fun CreateRectRgn(left: Int, top: Int, right: Int, bottom: Int): Pointer?
        }

        @Suppress("FunctionName")
        private interface Ole32 : Library {
            fun CoInitializeEx(reserved: Pointer?, model: Int): Int
            fun CoTaskMemFree(memory: Pointer?)
        }

        private val loader: Loader by lazy {
            val bundled = System.getProperty("compose.application.resources.dir")?.let { File(it, "WebView2Loader.dll") }?.takeIf { it.isFile }
            Native.load(bundled?.path ?: "WebView2Loader", Loader::class.java)
        }
        private val user32 by lazy { Native.load("user32", User32::class.java) }
        private val kernel32 by lazy { Native.load("kernel32", Kernel32::class.java) }
        private val gdi32 by lazy { Native.load("gdi32", Gdi32::class.java) }
        private val ole32 by lazy { Native.load("ole32", Ole32::class.java) }


        // Win32
        private const val GWL_STYLE = -16
        private const val WS_CHILD = 0x40000000L
        private const val WS_VISIBLE = 0x10000000L
        private const val WS_CLIPSIBLINGS = 0x04000000L
        private const val WS_CLIPCHILDREN = 0x02000000L
        private const val SWP_NOACTIVATE = 0x0010
        private const val SWP_NOOWNERZORDER = 0x0200
        private const val SWP_NOSIZE = 0x0001
        private const val SWP_NOMOVE = 0x0002
        private val HWND_TOP: Pointer? = null
        private const val WM_APP = 0x8000

        // COM: IUnknown, then each interface's own methods, in WebView2.h's order
        private const val QUERY_INTERFACE = 0
        private const val ADD_REF = 1
        private const val RELEASE = 2
        private const val CREATE_CONTROLLER = 3 // ICoreWebView2Environment
        private const val PUT_BOUNDS = 6 // ICoreWebView2Controller
        private const val PUT_ZOOM_FACTOR = 8
        private const val CLOSE = 24
        private const val GET_CORE_WEBVIEW2 = 25
        private const val PUT_DEFAULT_BACKGROUND_COLOR = 27 // ICoreWebView2Controller2
        private const val GET_SETTINGS = 3 // ICoreWebView2
        private const val NAVIGATE = 5
        private const val POST_WEB_MESSAGE_AS_STRING = 33
        private const val ADD_WEB_MESSAGE_RECEIVED = 34
        private const val REMOVE_WEB_MESSAGE_RECEIVED = 35
        private const val PUT_IS_STATUS_BAR_ENABLED = 10 // ICoreWebView2Settings
        private const val PUT_ARE_DEV_TOOLS_ENABLED = 12
        private const val PUT_ARE_DEFAULT_CONTEXT_MENUS_ENABLED = 14
        private const val PUT_IS_ZOOM_CONTROL_ENABLED = 18
        private const val PUT_ARE_BROWSER_ACCELERATOR_KEYS_ENABLED = 24 // ICoreWebView2Settings3
        private const val TRY_GET_WEB_MESSAGE_AS_STRING = 5 // ICoreWebView2WebMessageReceivedEventArgs

        private val UNKNOWN = guid("00000000-0000-0000-C000-000000000046")
        private val CONTROLLER2 = guid("c979903e-d4ca-4228-92eb-47ee3fa96eab")
        private val SETTINGS3 = guid("fdb5ab74-af33-4854-84f0-0a631deb5eba")
        private val ENVIRONMENT_COMPLETED = guid("4e8a3389-c9d8-4bd2-b6b5-124fee6cc14d")
        private val CONTROLLER_COMPLETED = guid("6c4819f3-c9b7-4260-8127-c9f5bde7f68c")
        private val MESSAGE_RECEIVED = guid("57213f19-00e6-49fa-8e07-898ea01ecbd2")

        // WebView2's environment, made once for every card, and who's waiting for it
        private var environment: Pointer? = null
        private var environmentFailed = false
        private val waitingForEnvironment = ArrayList<(Pointer?) -> Unit>()

        /** Gives [then] WebView2's environment, made the first time, or null if it can't be. The card thread only. */
        private fun environment(then: (Pointer?) -> Unit) {
            environment?.let { return then(it) }
            if (environmentFailed) return then(null)
            waitingForEnvironment += then
            if (waitingForEnvironment.size > 1) return
            val folder = (profile ?: File(System.getProperty("java.io.tmpdir"), "mizune-webview2")).apply { mkdirs() }
            val made = handler(ENVIRONMENT_COMPLETED) { args ->
                val hr = args[1] as Int
                val env = args[2] as Pointer?
                if (hr == 0 && env != null) { env.call(ADD_REF); environment = env } else environmentFailed = true
                val waiting = waitingForEnvironment.toList()
                waitingForEnvironment.clear()
                waiting.forEach { it(environment) }
            }
            val hr = runCatching { loader.CreateCoreWebView2EnvironmentWithOptions(null, WString(folder.path), null, made) }.getOrDefault(-1)
            if (hr != 0) {
                environmentFailed = true
                val waiting = waitingForEnvironment.toList()
                waitingForEnvironment.clear()
                waiting.forEach { it(null) }
            }
        }

        // the card thread, which has COM and a message loop, and what's to be run on it
        private val tasks = ConcurrentLinkedQueue<() -> Unit>()
        private val later = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "Mizune card timer").apply { isDaemon = true } }
        private val threadId: Int by lazy {
            val ready = CountDownLatch(1)
            var id = 0
            Thread({
                ole32.CoInitializeEx(null, 2) // apartment-threaded, as WebView2 needs
                val msg = Memory(64)
                // a message queue, so it can be posted to
                user32.PeekMessageW(msg, null, 0, 0, 0)
                id = kernel32.GetCurrentThreadId()
                ready.countDown()
                while (user32.GetMessageW(msg, null, 0, 0) > 0) {
                    if (msg.getPointer(0) == null && msg.getInt(8) == WM_APP) {
                        while (true) {
                            val task = tasks.poll() ?: break
                            runCatching(task).exceptionOrNull()?.printStackTrace()
                        }
                    } else {
                        user32.TranslateMessage(msg)
                        user32.DispatchMessageW(msg)
                    }
                }
            }, "Mizune card views").apply { isDaemon = true; start() }
            ready.await()
            id
        }

        private fun onThread(block: () -> Unit) {
            if (!available) return
            tasks.add(block)
            user32.PostThreadMessageW(threadId, WM_APP, null, null)
        }

        // where WebView2 keeps its profile: next to the cards' pages, in the app's cache
        @Volatile private var profile: File? = null

        /** Calls the COM method at [slot] of [this] interface. */
        private fun Pointer.call(slot: Int, vararg args: Any?): Int {
            val method = getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE)
            return Function.getFunction(method).invokeInt(arrayOf(this, *args))
        }

        private fun query(of: Pointer, iid: ByteArray): Pointer? {
            val out = PointerByReference()
            return if (of.call(QUERY_INTERFACE, Memory(16).apply { write(0, iid, 0, 16) }, out) == 0) out.value else null
        }

        private fun interface QueryInterface : Callback {
            fun invoke(self: Pointer?, iid: Pointer?, out: Pointer?): Int
        }

        private fun interface Counted : Callback {
            fun invoke(self: Pointer?): Int
        }

        private fun interface Invoke : Callback {
            fun invoke(self: Pointer?, a: Pointer?, b: Pointer?): Int
        }

        private fun interface InvokeResult : Callback {
            fun invoke(self: Pointer?, hr: Int, result: Pointer?): Int
        }

        // the COM objects made here, and their methods, kept for as long as WebView2 may call them
        // (a few for each card shown)
        private val kept = java.util.Collections.synchronizedList(ArrayList<Any>())

        /**
         * A COM object of the handler interface [iid], whose Invoke gives [invoke] its arguments:
         * itself, then the interface's own two. It lives as long as the app.
         */
        private fun handler(iid: ByteArray, invoke: (Array<Any?>) -> Unit): Pointer {
            val query = QueryInterface { self, asked, out ->
                val id = asked?.getByteArray(0, 16)
                if (id != null && (id.contentEquals(iid) || id.contentEquals(UNKNOWN))) {
                    out?.setPointer(0, self)
                    0
                } else {
                    out?.setPointer(0, null)
                    0x80004002.toInt() // E_NOINTERFACE
                }
            }
            val count = Counted { 1 }
            // the completed handlers' second argument is an HRESULT, the event handlers' an interface
            val call: Callback = if (iid === MESSAGE_RECEIVED) {
                Invoke { self, a, b -> runCatching { invoke(arrayOf(self, a, b)) }.exceptionOrNull()?.printStackTrace(); 0 }
            } else {
                InvokeResult { self, hr, result -> runCatching { invoke(arrayOf(self, hr, result)) }.exceptionOrNull()?.printStackTrace(); 0 }
            }
            val table = Memory(4L * Native.POINTER_SIZE)
            listOf(query, count, count, call).forEachIndexed { i, method ->
                table.setPointer(i.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(method))
            }
            val self = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, table) }
            kept.addAll(listOf(query, count, call, table, self))
            return self
        }

        /** A GUID as it's laid out in memory. */
        private fun guid(text: String): ByteArray {
            val hex = text.replace("-", "")
            fun bytes(from: Int, to: Int) = (from until to step 2).map { hex.substring(it, it + 2).toInt(16).toByte() }
            return (bytes(0, 8).reversed() + bytes(8, 12).reversed() + bytes(12, 16).reversed() + bytes(16, 32)).toByteArray()
        }
    }
}
