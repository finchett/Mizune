package app.mizune.anki

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AnkiTransportTest {
    @Test
    fun invalidSavedAddressesReportAnkiErrorsWhenReadingDecks() {
        for (address in listOf(
            "", "http://", "http:///path", "localhost:8766", "http://bad host", "file:///anki",
            "http://localhost:", "http://localhost:abc", "http://localhost:65536",
        )) {
            assertNull(ankiConnectUri(address), address)
            assertFailsWith<AnkiException>(address) {
                AnkiConnect(address).deckWords(setOf("Mining")) { _, _ -> "Word" }
            }
        }
    }

    @Test
    fun customWebAddressesKeepTheirPathAndPort() {
        for (address in listOf("http://[::1]:8766", "https://anki.example.org", "HTTPS://anki.example.org:8443/api?key=test")) {
            assertEquals(address, ankiConnectUri(address)?.toString())
        }
    }
}
