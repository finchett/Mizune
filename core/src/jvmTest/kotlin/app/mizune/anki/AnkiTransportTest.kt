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
            "http://:8766", "http://[::1", "http://localhost/%zz", "http://bad..host:8766",
            "http://localhost:", "http://localhost:abc", "http://localhost:0", "http://localhost:65536",
            "http://localhost:-1", "http://localhost:+1", "http://anki_server:-1", "http://127.1:",
        )) {
            assertNull(ankiConnectUri(address), address)
            assertFailsWith<AnkiException>(address) {
                AnkiConnect(address).deckWords(setOf("Mining")) { _, _ -> "Word" }
            }
        }
    }

    @Test
    fun customWebAddressesKeepTheirPathAndPort() {
        for (address in listOf(
            "http://[::1]:8766", "https://anki.example.org", "HTTPS://anki.example.org:8443/api?key=test",
            "http://127.1:8766", "http://anki_server:8766", "https://anki_server/anki",
        )) {
            assertEquals(address, ankiConnectUri(address)?.toString())
        }
    }
}
