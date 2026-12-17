package app.mizune.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.anki.AnkiConnect
import app.mizune.browser.ExtensionEngine.AnkiStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalTestApi::class)
class AnkiWarningTest {
    @Test
    fun closedThenRunningThenConnected() = runDesktopComposeUiTest {
        var enabled by mutableStateOf(false)
        val checks = AtomicInteger()
        val running = AtomicBoolean()
        val connected = AtomicBoolean()
        setContent {
            val warning = rememberAnkiWarning(
                AnkiConnect.DEFAULT_URL.takeIf { enabled }, focused = true,
                version = { checks.incrementAndGet(); if (connected.get()) 6 else error("offline") },
                running = running::get,
                open = { running.set(true); AnkiStart.Opening },
            )
            PlayerMenu(expanded = true, onDismiss = {}) {
                if (warning != null) AnkiBanner(warning)
            }
        }
        waitForIdle()
        assertEquals(0, checks.get())
        enabled = true
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Open Anki").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Anki isn't running").assertExists()
        onNodeWithText("Open Anki").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(running.get())
        connected.set(true)
        onNodeWithText("Retry").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Retry").fetchSemanticsNodes().isEmpty() }
        onNodeWithText("Open Anki").assertDoesNotExist()
    }

    @Test
    fun pendingIsQuietAndPollingClearsTheWarning() = runDesktopComposeUiTest {
        val answer = CountDownLatch(1)
        val connected = AtomicBoolean()
        setContent {
            val warning = rememberAnkiWarning(
                AnkiConnect.DEFAULT_URL, focused = true,
                version = { answer.await(5, TimeUnit.SECONDS); if (connected.get()) 6 else 0 },
                running = { true },
            )
            if (warning != null) AnkiBanner(warning)
        }
        waitForIdle()
        onNodeWithText("Retry").assertDoesNotExist()
        onNodeWithText("Open Anki").assertDoesNotExist()
        answer.countDown()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty() }
        connected.set(true)
        mainClock.advanceTimeBy(5_100)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Retry").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun customAddressRecoversOnFocus() = runDesktopComposeUiTest {
        var focused by mutableStateOf(true)
        var navigated = false
        val connected = AtomicBoolean()
        val localChecks = AtomicInteger()
        setContent {
            val warning = rememberAnkiWarning(
                "http://example.invalid", focused,
                version = { if (connected.get()) 6 else 0 },
                running = { localChecks.incrementAndGet(); false },
            )
            if (warning != null) AnkiBanner(warning) { navigated = true }
        }
        val message = "AnkiConnect isn't responding"
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(message).performClick()
        assertTrue(navigated)
        assertEquals(0, localChecks.get())
        focused = false
        waitForIdle()
        connected.set(true)
        focused = true
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(message).fetchSemanticsNodes().isEmpty() }
    }
}
