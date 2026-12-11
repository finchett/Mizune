package app.mizune.desktop

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot

/**
 * Moves the macOS window buttons (traffic lights) and fades them, which AWT has no API for.
 * Talks to AppKit through the Objective-C runtime, on the main thread via libdispatch, the way
 * Electron's trafficLightPosition does. AppKit lays the title bar out again on resize, putting
 * the lights back where it wants them, so they're moved again on the main thread as soon as it
 * does, before the window is drawn.
 */
object MacTrafficLights {
    /** The window's corner radius in points, read from AppKit once the window exists. */
    var cornerRadius by mutableStateOf(16.0)
        private set

    /**
     * Whether the window's in macOS's own full screen, the green button's, where the lights are
     * gone from the header. AWT's placement doesn't always hear of it, so it's read from AppKit.
     */
    var fullScreen by mutableStateOf(false)
        private set

    /** Radius of one light, and the distance between neighbouring lights' centres. */
    const val LIGHT_RADIUS = 7.0
    const val LIGHT_SPACING = 20.0
    private val DEBUG = System.getProperty("mizune.debugLights") != null
    private const val NS_WINDOW_STYLE_MASK_FULL_SCREEN = 1L shl 14

    private val objc by lazy { NativeLibrary.getInstance("objc") }
    private val msgSend by lazy { objc.getFunction("objc_msgSend") }
    // Intel returns large structs through a hidden pointer, via a separate entry point
    private val msgSendStret by lazy {
        if (Platform.isARM()) msgSend else objc.getFunction("objc_msgSend_stret")
    }
    private val dispatch by lazy { Native.load("System", Dispatch::class.java) }
    private val mainQueue by lazy { NativeLibrary.getInstance("System").getGlobalVariableAddress("_dispatch_main_q") }

    @Suppress("FunctionName")
    private interface Dispatch : Library {
        fun dispatch_async_f(queue: Pointer, context: Pointer?, work: Work)
    }

    private fun interface Work : Callback {
        fun invoke(context: Pointer?)
    }

    @Structure.FieldOrder("x", "y", "width", "height")
    class Rect : Structure(), Structure.ByValue {
        @JvmField var x = 0.0
        @JvmField var y = 0.0
        @JvmField var width = 0.0
        @JvmField var height = 0.0
    }

    @Structure.FieldOrder("x", "y")
    class Point(@JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0) : Structure(), Structure.ByValue

    // AppKit's own layout, remembered the first time, so repeated calls don't keep adding the inset
    private var baseTitlebarHeight = 0.0
    // callbacks must stay reachable until the main thread has run them
    private val pending = java.util.Collections.synchronizedSet(HashSet<Work>())

    // the last placement asked for, and the window it's kept up in; main thread only
    private var lightCenter = -1.0
    private var watched: Pointer? = null
    private var placing = false

    private fun interface Relayout : Callback {
        fun invoke(self: Pointer?, cmd: Pointer?, notification: Pointer?)
    }

    // AppKit calls this the moment it has moved the title bar or a light, or resized the window
    private val relayout = Relayout { _, _, _ ->
        runCatching {
            watched?.let { window ->
                val full = sendLong(window, "styleMask") and NS_WINDOW_STYLE_MASK_FULL_SCREEN != 0L
                if (full != fullScreen) Snapshot.withMutableSnapshot { fullScreen = full }
            }
        }
        if (!placing && lightCenter >= 0) runCatching { watched?.let(::place) }
    }

    /** An Objective-C object whose relayout: is [relayout], to sign up for AppKit's notifications. */
    private val observer: Pointer by lazy {
        val observerClass = objc.getFunction("objc_allocateClassPair")
            .invokePointer(arrayOf(cls("NSObject"), "MizuneTrafficLights", 0L))
        objc.getFunction("class_addMethod").invokeInt(arrayOf(observerClass, sel("relayout:"), relayout, "v@:@"))
        objc.getFunction("objc_registerClassPair").invokeVoid(arrayOf(observerClass))
        send(send(observerClass, "alloc"), "init")!!
    }

    /**
     * Centres the first light [center] points in from the top and left, and shows or fades them.
     * No-op off macOS.
     *
     * A new title makes AppKit put the lights back where it wants them, so [title] is set here
     * first, in the same turn as the move; AWT setting the same title again changes nothing.
     */
    fun apply(visible: Boolean, center: Double, title: String) {
        if (!isMac) return
        onMain {
            val result = runCatching {
                val window = appWindow() ?: return@onMain
                sendVoid(window, "setTitle:", nsString(title))
                val responds = sendLong(window, "respondsToSelector:", sel("_cornerRadius")) and 0xFF
                if (responds != 0L) {
                    val radius = msgSend.invokeDouble(arrayOf(window, sel("_cornerRadius")))
                    if (radius > 0 && radius != cornerRadius) Snapshot.withMutableSnapshot { cornerRadius = radius }
                }

                lightCenter = center
                val container = place(window) ?: return@onMain
                watch(window)
                // the buttons' own alpha is ignored by the titlebar on recent macOS; fading the
                // whole (transparent) titlebar container works
                sendVoid(send(container, "animator"), "setAlphaValue:", if (visible) 1.0 else 0.0)
                if (DEBUG) println("lights: visible=$visible window=${sendLong(window, "windowNumber")}")
            }
            if (DEBUG) result.exceptionOrNull()?.printStackTrace()
        }
    }

    /** Moves the lights to [lightCenter] in [window], unless it's full screen. Main thread only. */
    private fun place(window: Pointer): Pointer? {
        // in full screen the lights live in the bar that slides down from the top, laid out
        // by AppKit; moving them there only has it put them back, a flicker on the way in
        if (sendLong(window, "styleMask") and NS_WINDOW_STYLE_MASK_FULL_SCREEN != 0L) return null
        val buttons = (0..2).map { send(window, "standardWindowButton:", it.toLong()) ?: return null }
        // buttons live in the titlebar view, inside the titlebar container (y grows upwards)
        val container = send(send(buttons[0], "superview"), "superview") ?: return null
        val center = lightCenter
        val contentHeight = frame(send(window, "contentView")).height
        val bar = frame(container)
        if (baseTitlebarHeight == 0.0) baseTitlebarHeight = bar.height
        val buttonHeight = frame(buttons[0]).height
        // the whole row the lights are centred in, and never so short that the buttons
        // are clipped at their new height
        val height = maxOf(baseTitlebarHeight, center * 2, center + buttonHeight / 2)
        // moving them posts the notifications [relayout] listens for
        placing = true
        try {
            sendVoid(container, "setFrame:", rect(bar.x, contentHeight - height, bar.width, height))
            buttons.forEachIndexed { i, button ->
                val f = frame(button)
                val x = center + i * LIGHT_SPACING - f.width / 2
                val y = height - center - f.height / 2
                sendVoid(button, "setFrameOrigin:", Point(x, y))
            }
        } finally {
            placing = false
        }
        return container
    }

    /**
     * Has AppKit call [relayout] when [window] resizes or it moves the title bar or a light, so
     * they never stay where it put them until the next frame. Signed up again each time, as
     * AppKit can make new title bar views (full screen does).
     */
    private fun watch(window: Pointer) {
        val buttons = (0..2).map { send(window, "standardWindowButton:", it.toLong()) ?: return }
        val container = send(send(buttons[0], "superview"), "superview") ?: return
        val center = send(cls("NSNotificationCenter"), "defaultCenter")
        sendVoid(center, "removeObserver:", observer)
        val resized = nsString("NSWindowDidResizeNotification")
        val moved = nsString("NSViewFrameDidChangeNotification")
        sendVoid(center, "addObserver:selector:name:object:", observer, sel("relayout:"), resized, window)
        for (name in listOf("NSWindowDidEnterFullScreenNotification", "NSWindowDidExitFullScreenNotification")) {
            sendVoid(center, "addObserver:selector:name:object:", observer, sel("relayout:"), nsString(name), window)
        }
        for (view in buttons + container) {
            sendVoid(center, "addObserver:selector:name:object:", observer, sel("relayout:"), moved, view)
        }
        watched = window
    }

    private fun nsString(value: String): Pointer =
        msgSend.invokePointer(arrayOf(cls("NSString"), sel("stringWithUTF8String:"), value))

    /** Debug only: prints where the first light is each second, to catch AppKit moving it back. */
    fun probe() {
        if (!isMac || !DEBUG) return
        Thread {
            while (true) {
                Thread.sleep(1000)
                onMain {
                    val window = appWindow() ?: return@onMain
                    val button = send(window, "standardWindowButton:", 0L) ?: return@onMain
                    val container = send(send(button, "superview"), "superview")
                    val f = frame(button)
                    val parent = send(button, "superview")
                    System.getProperty("mizune.snapTitlebar")?.let { path -> snapshot(parent!!, path) }
                    println("probe: light0 x=${f.x} y=${f.y} bar=${frame(container).height} parentFlipped=${sendLong(parent!!, "isFlipped") and 0xFF} parentH=${frame(parent).height} parentY=${frame(parent).y}")
                }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Debug only: renders [view] (and its subviews) to a PNG, no screen-recording permission needed. */
    private fun snapshot(view: Pointer, path: String) {
        val bounds = msgSendStret.invoke(Rect::class.java, arrayOf(view, sel("bounds"))) as Rect
        val rep = msgSend.invokePointer(arrayOf(view, sel("bitmapImageRepForCachingDisplayInRect:"), bounds))
        sendVoid(view, "cacheDisplayInRect:toBitmapImageRep:", bounds, rep)
        val props = send(cls("NSDictionary"), "dictionary")!!
        val png = msgSend.invokePointer(arrayOf(rep, sel("representationUsingType:properties:"), 4L, props))
        val nsPath = msgSend.invokePointer(arrayOf(cls("NSString"), sel("stringWithUTF8String:"), path))
        sendVoid(png, "writeToFile:atomically:", nsPath, 1.toByte())
    }

    /**
     * The app's (single) AWT window: an AWTWindow_Normal, as opposed to file dialogs and menus.
     * Asked as a kind of class, not by name: once something observes the window (full screen
     * does), AppKit swaps its class for a subclass, NSKVONotifying_AWTWindow_Normal, and a match
     * by name stopped finding it, which left the lights wherever AppKit put them.
     */
    private fun appWindow(): Pointer? {
        val app = send(cls("NSApplication"), "sharedApplication")
        val windows = send(app, "windows") ?: return null
        val awtWindow = cls("AWTWindow_Normal")
        val count = sendLong(windows, "count")
        for (i in 0 until count) {
            val w = send(windows, "objectAtIndex:", i) ?: continue
            val isAwt = sendLong(w, "isKindOfClass:", awtWindow) and 0xFF != 0L
            val visible = sendLong(w, "isVisible") and 0xFF != 0L
            if (DEBUG) {
                val className = objc.getFunction("object_getClassName").invokeString(arrayOf(w), false)
                println("lights: window class=$className visible=$visible")
            }
            if (isAwt && visible) return w
        }
        return null
    }

    private fun onMain(block: () -> Unit) {
        lateinit var work: Work
        work = Work {
            try { block() } finally { pending.remove(work) }
        }
        pending.add(work)
        dispatch.dispatch_async_f(mainQueue, null, work)
    }

    private fun cls(name: String): Pointer = objc.getFunction("objc_getClass").invokePointer(arrayOf(name))
    private fun sel(name: String): Pointer = objc.getFunction("sel_registerName").invokePointer(arrayOf(name))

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

    private fun frame(view: Pointer?): Rect =
        msgSendStret.invoke(Rect::class.java, arrayOf(view, sel("frame"))) as Rect

    private fun rect(x: Double, y: Double, width: Double, height: Double) =
        Rect().apply { this.x = x; this.y = y; this.width = width; this.height = height }
}
