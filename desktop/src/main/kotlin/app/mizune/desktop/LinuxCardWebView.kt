package app.mizune.desktop

import app.mizune.desktop.CardWebView.Box
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.Window
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

/**
 * A card drawn by WebKitGTK, the web engine GNOME's apps use, as Anki's reviewer draws it, scripts
 * and all. AWT has no web view, so it's a GTK window embedded (XEmbed's GtkPlug) in the X window
 * Compose draws the app into, the size of what's in sight of the card, rounded at the corners by
 * its shape, with the web view inside it where the card is. GTK runs on a thread of its own. The
 * system's WebKitGTK is used, if it has one (libwebkit2gtk-4.1, or 4.0).
 */
internal class LinuxCardWebView(
    private val window: Window?,
    private val behind: Int,
    private val listener: CardWebView.Listener,
) : CardWebView {
    // the GTK thread only
    private var plug: Pointer? = null
    private var fixed: Pointer? = null
    private var web: Pointer? = null
    private var pageUrl: String? = null
    private var closed = false
    @Volatile private var failed = false
    private var drawn = false
    private var wanted = false
    private var showing = false
    // whether its shape lets it be seen: from when it's shown until it's faded
    private var seen = false
    private var placed: Placed? = null
    private var zoom = 1.0
    // on the event thread: the X window Compose draws into, where it is in the window, and its scale
    private var canvas = 0L
    private var canvasAt = java.awt.Point(0, 0)
    private var scale = 1.0
    @Volatile private var card: Box? = null
    @Volatile private var cardZoom = 1.0
    private val id = nextId++

    /** In the canvas window's pixels: what's in sight, and the card within it. */
    private data class Placed(val x: Int, val y: Int, val width: Int, val height: Int, val cardX: Int, val cardY: Int, val cardWidth: Int, val cardHeight: Int, val radius: Int)

    override fun load(page: File, folder: File) {
        val url = page.toPath().toUri().toString()
        onThread {
            drawn = false
            pageUrl = url
            web?.let { webkit.webkit_web_view_load_uri(it, url) }
        }
    }

    override fun place(card: Box, visible: Box, zoom: Double, radius: Double) {
        this.card = card
        cardZoom = zoom
        if (canvas == 0L && !failed) {
            val parent = window?.let(CardWebView::canvas)
            val xid = parent?.let { runCatching { Native.getComponentID(it) }.getOrDefault(0L) } ?: 0L
            if (parent == null || xid == 0L) {
                failed = true
                listener.onUnavailable()
                return
            }
            canvas = xid
            canvasAt = SwingUtilities.convertPoint(parent, 0, 0, (window as? javax.swing.RootPaneContainer)?.contentPane ?: parent)
            scale = parent.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        }
        val parent = canvas.takeIf { it != 0L } ?: return
        if (!ready) {
            if (!failed) { failed = true; listener.onUnavailable() }
            return
        }
        fun px(v: Double) = (v * scale).roundToInt()
        val seen = if (visible.width > 0 && visible.height > 0) visible else Box(card.x, card.y, 0.0, 0.0)
        val x = px(seen.x)
        val y = px(seen.y)
        val at = Placed(
            x, y, px(seen.x + seen.width) - x, px(seen.y + seen.height) - y,
            px(card.x) - x, px(card.y) - y, px(card.x + card.width) - px(card.x), px(card.y + card.height) - px(card.y), px(radius),
        )
        val pageZoom = zoom * scale
        onThread {
            this.zoom = pageZoom
            if (plug == null) create(parent) ?: return@onThread
            if (placed != at) {
                placed = at
                arrange()
            }
            web?.let { if (webkit.webkit_web_view_get_zoom_level(it) != pageZoom) webkit.webkit_web_view_set_zoom_level(it, pageZoom) }
        }
    }

    override fun show(shown: Boolean) = onThread {
        wanted = shown
        update()
    }

    override fun close() = onThread {
        closed = true
        views.remove(id)
        plug?.let { gtk.gtk_widget_destroy(it) }
        plug = null; fixed = null; web = null
    }

    /** The plug in Compose's window, and the web view in it. The GTK thread only. */
    private fun create(parent: Long): Pointer? {
        if (closed) return null
        val plug = gtk.gtk_plug_new(parent) ?: return null.also { unavailable() }
        // out of the window until it's placed
        gtk.gtk_widget_realize(plug)
        gtk.gtk_widget_get_window(plug)?.let { gdk.gdk_window_move_resize(it, -4000, -4000, 1, 1) }
        val fixed = gtk.gtk_fixed_new()
        val context = context ?: webkit.webkit_web_context_new().also { context = it }
        val web = webkit.webkit_web_view_new_with_context(context) ?: return null.also { gtk.gtk_widget_destroy(plug); unavailable() }
        // what's around the card, until the page has drawn it
        val colour = rgba(behind)
        webkit.webkit_web_view_set_background_color(web, colour)
        gtk.gtk_container_add(fixed, web)
        gtk.gtk_container_add(plug, fixed)
        // the colour around the card, not the theme's, wherever WebKit's yet to draw
        val css = gtk.gtk_css_provider_new()
        val r = behind shr 16 and 0xFF
        val g = behind shr 8 and 0xFF
        val b = behind and 0xFF
        gtk.gtk_css_provider_load_from_data(css, "* { background: rgb($r, $g, $b); }", -1L, null)
        gtk.gtk_style_context_add_provider(gtk.gtk_widget_get_style_context(plug), css, 800)
        gobject.g_object_unref(css)
        val content = webkit.webkit_web_view_get_user_content_manager(web)
        webkit.webkit_user_content_manager_register_script_message_handler(content, HANDLER)
        gobject.g_signal_connect_data(content, "script-message-received::$HANDLER", received, Pointer(id), null, 0)
        views[id] = this
        // the scroll wheel's for the pane under the card, which has nothing to scroll
        gobject.g_signal_connect_data(web, "scroll-event", scrolled, Pointer(id), null, 0)
        gtk.gtk_widget_realize(plug)
        gtk.gtk_widget_get_window(plug)?.let { gdk.gdk_window_set_background_rgba(it, colour) }
        gtk.gtk_widget_show_all(plug)
        // shaped away until it's shown ([shape]), but mapped, so WebKit draws it
        gtk.gtk_widget_get_window(plug)?.let { gdk.gdk_window_shape_combine_region(it, cairo.cairo_region_create(), 0, 0) }
        x11.XMapRaised(display(), gtk.gtk_plug_get_id(plug))
        this.plug = plug
        this.fixed = fixed
        this.web = web
        webkit.webkit_web_view_set_zoom_level(web, zoom)
        pageUrl?.let { webkit.webkit_web_view_load_uri(web, it) }
        arrange()
        return plug
    }

    /** Puts the plug and the web view in it where [placed] says. The GTK thread only. */
    private fun arrange() {
        val plug = plug ?: return
        val web = web ?: return
        val at = placed ?: return
        val gdkWindow = gtk.gtk_widget_get_window(plug) ?: return
        val g = gdk.gdk_window_get_scale_factor(gdkWindow).coerceAtLeast(1)
        gtk.gtk_fixed_move(fixed!!, web, at.cardX / g, at.cardY / g)
        gtk.gtk_widget_set_size_request(web, at.cardWidth / g, at.cardHeight / g)
        gtk.gtk_window_resize(plug, (at.width / g).coerceAtLeast(1), (at.height / g).coerceAtLeast(1))
        // out of sight, it's also out of the window, just above its top left
        val w = (at.width / g).coerceAtLeast(1)
        val h = (at.height / g).coerceAtLeast(1)
        if (seen) gdk.gdk_window_move_resize(gdkWindow, at.x / g, at.y / g, w, h) else gdk.gdk_window_move_resize(gdkWindow, -w - 64, -h - 64, w, h)
        shape(gdkWindow, at, g)
        gdk.gdk_flush()
    }

    /**
     * Rounds the plug's corners as the card's are, row by row, or while it's not to be seen, shapes
     * it away altogether: it's kept mapped, as WebKit draws nothing for an unmapped window, so the
     * card's drawn before it's shown.
     */
    private fun shape(gdkWindow: Pointer, at: Placed, g: Int) {
        val region = cairo.cairo_region_create()
        if (!seen) {
            gdk.gdk_window_shape_combine_region(gdkWindow, region, 0, 0)
            cairo.cairo_region_destroy(region)
            return
        }
        val r = at.radius / g
        val left = at.cardX / g
        val top = at.cardY / g
        val width = at.cardWidth / g
        val height = at.cardHeight / g
        val rect = Memory(16)
        fun add(x: Int, y: Int, w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            rect.setInt(0, x); rect.setInt(4, y); rect.setInt(8, w); rect.setInt(12, h)
            cairo.cairo_region_union_rectangle(region, rect)
        }
        add(left, top + r, width, height - 2 * r)
        for (i in 0 until r) {
            val dy = r - i - 0.5
            val inset = (r - kotlin.math.sqrt((r * r - dy * dy).coerceAtLeast(0.0))).roundToInt()
            add(left + inset, top + i, width - 2 * inset, 1)
            add(left + inset, top + height - 1 - i, width - 2 * inset, 1)
        }
        gdk.gdk_window_shape_combine_region(gdkWindow, region, 0, 0)
        cairo.cairo_region_destroy(region)
    }

    /** Shows or hides the card as [drawn] and [wanted] say; the page fades itself in and out. The GTK thread only. */
    private fun update() {
        val plug = plug ?: return
        val show = drawn && wanted
        if (show == showing) return
        showing = show
        if (show) {
            seen = true
            arrange()
            web?.let { webkit.webkit_web_view_run_javascript(it, "mizuneShow(true)", null, null, null) }
        } else {
            web?.let { webkit.webkit_web_view_run_javascript(it, "mizuneShow(false)", null, null, null) }
            // shaped away once it's faded
            timer.schedule({ onThread { if (!showing) { seen = false; arrange() } } }, 160, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    private fun unavailable() {
        if (failed) return
        failed = true
        SwingUtilities.invokeLater { listener.onUnavailable() }
    }

    /** A turn of the wheel over the card, of [notches] at [x], [y] in the web view's own pixels. The GTK thread. */
    private fun wheel(x: Double, y: Double, notches: Double) {
        val card = card ?: return
        val w = window ?: return
        val g = plug?.let(gtk::gtk_widget_get_window)?.let(gdk::gdk_window_get_scale_factor)?.coerceAtLeast(1) ?: 1
        CardWebView.wheel(w, canvasAt.x + card.x + x * g / scale, canvasAt.y + card.y + y * g / scale, notches)
    }

    /** What the page says: its height in CSS px. The GTK thread. */
    private fun received(text: String) {
        val h = text.toDoubleOrNull() ?: return
        drawn = true
        update()
        SwingUtilities.invokeLater { listener.onHeight(h) }
    }

    companion object {
        private const val HANDLER = "mizune"
        private var nextId = 1L

        /**
         * Whether there's WebKitGTK to draw cards with, and an X display (Wayland's, too, through
         * XWayland). Not from the AppImage, whose own older GLib the system's WebKitGTK would be
         * loaded against.
         */
        val available: Boolean by lazy {
            val appImageGlib = System.getenv("APPDIR")?.let { File(it, "usr/lib/libglib-2.0.so.0").exists() } == true
            isLinux && !appImageGlib && System.getenv("DISPLAY") != null &&
                runCatching { webkit; jsc; gtk; gdk; x11; cairo; gobject; glib; true }.getOrDefault(false)
        }

        @Suppress("FunctionName")
        private interface Gtk : Library {
            fun gtk_init_check(argc: Pointer?, argv: Pointer?): Boolean
            fun gtk_main()
            fun gtk_main_quit()
            fun gtk_plug_new(socket: Long): Pointer?
            fun gtk_plug_get_id(plug: Pointer): Long
            fun gtk_fixed_new(): Pointer
            fun gtk_fixed_move(fixed: Pointer, child: Pointer, x: Int, y: Int)
            fun gtk_container_add(container: Pointer, child: Pointer)
            fun gtk_widget_realize(widget: Pointer)
            fun gtk_css_provider_new(): Pointer
            fun gtk_css_provider_load_from_data(provider: Pointer, data: String, length: Long, error: Pointer?): Boolean
            fun gtk_widget_get_style_context(widget: Pointer): Pointer
            fun gtk_style_context_add_provider(context: Pointer, provider: Pointer, priority: Int)
            fun gtk_widget_show_all(widget: Pointer)
            fun gtk_widget_destroy(widget: Pointer)
            fun gtk_widget_set_size_request(widget: Pointer, width: Int, height: Int)
            fun gtk_widget_get_window(widget: Pointer): Pointer?
            fun gtk_window_resize(window: Pointer, width: Int, height: Int)
        }

        @Suppress("FunctionName")
        private interface Gdk : Library {
            fun gdk_set_allowed_backends(backends: String)
            fun gdk_threads_init()
            fun gdk_threads_enter()
            fun gdk_threads_leave()
            fun gdk_threads_add_idle(function: Idle, data: Pointer?): Int
            fun gdk_window_move_resize(window: Pointer, x: Int, y: Int, width: Int, height: Int)
            fun gdk_window_shape_combine_region(window: Pointer, region: Pointer, x: Int, y: Int)
            fun gdk_window_set_background_rgba(window: Pointer, rgba: Pointer)
            fun gdk_window_get_scale_factor(window: Pointer): Int
            fun gdk_x11_get_default_xdisplay(): Pointer
            fun gdk_flush()
            fun gdk_event_get_coords(event: Pointer, x: Pointer, y: Pointer): Boolean
            fun gdk_event_get_scroll_direction(event: Pointer, direction: Pointer): Boolean
            fun gdk_event_get_scroll_deltas(event: Pointer, x: Pointer, y: Pointer): Boolean
        }

        @Suppress("FunctionName")
        private interface WebKit : Library {
            fun webkit_web_context_new(): Pointer
            fun webkit_web_view_new_with_context(context: Pointer): Pointer?
            fun webkit_web_view_load_uri(web: Pointer, uri: String)
            fun webkit_web_view_set_zoom_level(web: Pointer, zoom: Double)
            fun webkit_web_view_get_zoom_level(web: Pointer): Double
            fun webkit_web_view_set_background_color(web: Pointer, rgba: Pointer)
            fun webkit_web_view_get_user_content_manager(web: Pointer): Pointer
            fun webkit_web_view_run_javascript(web: Pointer, script: String, cancellable: Pointer?, callback: Pointer?, data: Pointer?)
            fun webkit_user_content_manager_register_script_message_handler(manager: Pointer, name: String): Boolean
            fun webkit_javascript_result_get_js_value(result: Pointer): Pointer
        }

        @Suppress("FunctionName")
        private interface JavaScriptCore : Library {
            fun jsc_value_to_string(value: Pointer): Pointer?
        }

        @Suppress("FunctionName")
        private interface GObject : Library {
            fun g_object_unref(instance: Pointer)
            fun g_signal_connect_data(instance: Pointer, signal: String, handler: Callback, data: Pointer?, destroy: Pointer?, flags: Int): Long
        }

        @Suppress("FunctionName")
        private interface GLib : Library {
            fun g_free(memory: Pointer?)
        }

        @Suppress("FunctionName")
        private interface Cairo : Library {
            fun cairo_region_create(): Pointer
            fun cairo_region_union_rectangle(region: Pointer, rect: Pointer): Int
            fun cairo_region_destroy(region: Pointer)
        }

        @Suppress("FunctionName")
        private interface X11 : Library {
            fun XMapRaised(display: Pointer, window: Long): Int
            fun XUnmapWindow(display: Pointer, window: Long): Int
        }

        fun interface Idle : Callback {
            fun invoke(data: Pointer?): Int
        }

        private fun interface Received : Callback {
            fun invoke(manager: Pointer?, result: Pointer?, data: Pointer?)
        }

        private fun <T : Library> lib(type: Class<T>, vararg names: String): T {
            var last: Throwable? = null
            for (name in names) runCatching { return Native.load(name, type) }.onFailure { last = it }
            throw last ?: UnsatisfiedLinkError(names.first())
        }

        private val webkit by lazy { lib(WebKit::class.java, "libwebkit2gtk-4.1.so.0", "libwebkit2gtk-4.0.so.37") }
        private val jsc by lazy { lib(JavaScriptCore::class.java, "libjavascriptcoregtk-4.1.so.0", "libjavascriptcoregtk-4.0.so.18") }
        private val gtk by lazy { lib(Gtk::class.java, "libgtk-3.so.0") }
        private val gdk by lazy { lib(Gdk::class.java, "libgdk-3.so.0") }
        private val gobject by lazy { lib(GObject::class.java, "libgobject-2.0.so.0") }
        private val glib by lazy { lib(GLib::class.java, "libglib-2.0.so.0") }
        private val cairo by lazy { lib(Cairo::class.java, "libcairo.so.2") }
        private val x11 by lazy { lib(X11::class.java, "libX11.so.6") }

        private fun display(): Pointer = gdk.gdk_x11_get_default_xdisplay()

        /** A GdkRGBA: four doubles, 0 to 1. */
        private fun rgba(argb: Int) = Memory(32).apply {
            setDouble(0, (argb shr 16 and 0xFF) / 255.0)
            setDouble(8, (argb shr 8 and 0xFF) / 255.0)
            setDouble(16, (argb and 0xFF) / 255.0)
            setDouble(24, 1.0)
        }

        // by their ids; the GTK thread only
        private val views = HashMap<Long, LinuxCardWebView>()

        // the cards' own WebKit, rather than its default, so it can be let go of on the GTK thread
        // before the app exits: WebKit aborts if what it holds is freed on another thread
        private var context: Pointer? = null

        private fun interface Scrolled : Callback {
            fun invoke(widget: Pointer?, event: Pointer?, data: Pointer?): Int
        }

        // a notch of the wheel up or down, or a touchpad's smooth scroll in notches, passed on
        private val scrolled = Scrolled { _, event, data ->
            runCatching {
                val view = views[Pointer.nativeValue(data ?: return@runCatching)] ?: return@runCatching
                event ?: return@runCatching
                val x = Memory(8)
                val y = Memory(8)
                gdk.gdk_event_get_coords(event, x, y)
                val direction = Memory(4)
                val notches = if (gdk.gdk_event_get_scroll_direction(event, direction)) {
                    when (direction.getInt(0)) { 0 -> -1.0; 1 -> 1.0; else -> 0.0 }
                } else {
                    val dx = Memory(8)
                    val dy = Memory(8)
                    gdk.gdk_event_get_scroll_deltas(event, dx, dy)
                    dy.getDouble(0)
                }
                if (notches != 0.0) view.wheel(x.getDouble(0), y.getDouble(0), notches)
            }.exceptionOrNull()?.printStackTrace()
            1 // WebKit needn't see it
        }

        private val received = Received { _, result, data ->
            runCatching {
                val view = views[Pointer.nativeValue(data ?: return@runCatching)] ?: return@runCatching
                val value = webkit.webkit_javascript_result_get_js_value(result ?: return@runCatching)
                val text = jsc.jsc_value_to_string(value) ?: return@runCatching
                val message = text.getString(0)
                glib.g_free(text)
                view.received(message)
            }.exceptionOrNull()?.printStackTrace()
        }

        // the GTK thread, and what's to be run on it
        private val tasks = ConcurrentLinkedQueue<() -> Unit>()
        private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "Mizune card timer").apply { isDaemon = true } }
        @Volatile private var started = false

        private val idle = Idle {
            while (true) {
                val task = tasks.poll() ?: break
                runCatching(task).exceptionOrNull()?.printStackTrace()
            }
            0 // run once
        }

        /** Whether GTK's started, on a thread of its own, starting it the first time. */
        private val ready: Boolean by lazy {
            val ready = java.util.concurrent.CountDownLatch(1)
            Thread({
                runCatching {
                    // GTK's X11 backend, which can be embedded in AWT's X window, even on Wayland
                    gdk.gdk_set_allowed_backends("x11")
                    // the GDK lock, which the JDK's own use of GTK (opening links) also takes
                    gdk.gdk_threads_init()
                    started = gtk.gtk_init_check(null, null)
                }.exceptionOrNull()?.printStackTrace()
                ready.countDown()
                if (started) {
                    gdk.gdk_threads_enter()
                    gtk.gtk_main()
                    gdk.gdk_threads_leave()
                }
            }, "Mizune card views").apply { isDaemon = true; start() }
            ready.await()
            // GTK's loop ends before the app does, or the C library's exit aborts in the middle of it
            if (started) Runtime.getRuntime().addShutdownHook(Thread {
                val done = java.util.concurrent.CountDownLatch(1)
                tasks.add {
                    views.values.toList().forEach { view -> view.plug?.let(gtk::gtk_widget_destroy); view.plug = null; view.web = null }
                    views.clear()
                    context?.let(gobject::g_object_unref)
                    context = null
                    gtk.gtk_main_quit()
                    done.countDown()
                }
                gdk.gdk_threads_add_idle(idle, null)
                done.await(1, java.util.concurrent.TimeUnit.SECONDS)
                Thread.sleep(50)
            })
            started
        }

        private fun onThread(block: () -> Unit) {
            if (!available || !ready) return
            tasks.add(block)
            gdk.gdk_threads_add_idle(idle, null)
        }
    }
}
