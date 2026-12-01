package app.mizune.desktop

import java.awt.Component
import java.awt.Window
import java.awt.event.MouseWheelEvent
import java.io.File
import javax.swing.SwingUtilities

/**
 * A card drawn by the system's own web engine, laid over the app's window where the preview has
 * room for it: WebKit on a Mac (MacCardWebView.kt), WebView2 on Windows (WindowsCardWebView.kt),
 * WebKitGTK on Linux (LinuxCardWebView.kt). It reports the page's height, in CSS px, to
 * [Listener.onHeight] once the card's drawn and whenever that changes, and to
 * [Listener.onUnavailable] that it can't be drawn at all.
 */
internal interface CardWebView {
    /** Shows [page], a file in [folder], which it may read the rest of the card's files from. */
    fun load(page: File, folder: File)

    /**
     * Lays the card over [card] in the window, in points from its top left, showing only what's in
     * [visible]; [zoom] is CSS px to points, and [radius] rounds the card's corners.
     */
    fun place(card: Box, visible: Box, zoom: Double, radius: Double)

    /** Shows the card once the page has drawn it, fading it in, or fades it out. */
    fun show(shown: Boolean)

    fun close()

    /** A rectangle in points from the window's top left. */
    data class Box(val x: Double, val y: Double, val width: Double, val height: Double)

    class Listener(val onHeight: (Double) -> Unit, val onUnavailable: () -> Unit)

    companion object {
        /** Whether this system has a web engine to draw cards with. */
        val available: Boolean by lazy {
            when {
                isMac -> MacCardWebView.available
                isWindows -> WindowsCardWebView.available
                isLinux -> LinuxCardWebView.available
                else -> false
            }
        }

        /**
         * A card view over [window], or wherever the app's window is if that's null (a Mac finds
         * its own); [behind] is the colour around the card, as 0xAARRGGBB, which an engine that
         * can't see through to the preview fades it from.
         */
        fun create(window: Window?, behind: Int, listener: Listener): CardWebView = when {
            isWindows -> WindowsCardWebView(window, behind, listener)
            isLinux -> LinuxCardWebView(window, behind, listener)
            else -> MacCardWebView(listener)
        }

        /**
         * A turn of the scroll wheel over the card, which the card's page has no use for: it's given
         * to what's under it in [window] at [x], [y] points, as [notches] of the wheel, so the pane
         * scrolls. On the event thread.
         */
        fun wheel(window: Window, x: Double, y: Double, notches: Double) = SwingUtilities.invokeLater {
            val root = (window as? javax.swing.RootPaneContainer)?.contentPane ?: return@invokeLater
            val inside = SwingUtilities.getDeepestComponentAt(root, x.toInt(), y.toInt()) ?: return@invokeLater
            val at = SwingUtilities.convertPoint(root, x.toInt(), y.toInt(), inside)
            val clicks = notches.toInt().takeIf { it != 0 } ?: if (notches < 0) -1 else 1
            val screen = runCatching { inside.locationOnScreen }.getOrNull() ?: java.awt.Point(0, 0)
            val event = MouseWheelEvent(
                inside, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(), 0, at.x, at.y, screen.x + at.x, screen.y + at.y,
                0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, clicks, notches,
            )
            inside.dispatchEvent(event)
        }

        /** The heavyweight component Compose draws the window into: the one the card goes over. */
        fun canvas(window: Window): Component? {
            fun find(c: Component): Component? {
                if (c is java.awt.Canvas) return c
                if (c is java.awt.Container) for (child in c.components) find(child)?.let { return it }
                return null
            }
            return find(window)
        }
    }
}
