package app.mizune.anki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnkiProblemTest {
    @Test fun skipsProviderUntilInstalledAndAllowed() {
        val unexpected = { throw AssertionError("Unexpected check") }
        assertEquals(AnkiProblem.Missing, ankiProblem({ false }, unexpected, unexpected))
        assertEquals(AnkiProblem.Permission, ankiProblem({ true }, { false }, unexpected))
    }

    @Test fun providerCanRecoverWithoutOpeningAnkiDroid() {
        val installed = { true }
        val permitted = { true }
        assertEquals(AnkiProblem.Unreachable, ankiProblem(installed, permitted) { false })
        assertEquals(AnkiProblem.Unreachable, ankiProblem(installed, permitted) { error("API disabled") })
        assertNull(ankiProblem(installed, permitted) { true })
    }
}
