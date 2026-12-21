package app.mizune

import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

/** The token store's encryption, with a key in memory in place of the Keystore's. */
class EncryptedSecretsTest {
    private class Strings(var writable: Boolean = true) : SecretStrings {
        val values = HashMap<String, String>()
        override fun get(name: String) = values[name]
        override fun put(name: String, value: String) = writable.also { if (it) values[name] = value }
        override fun remove(name: String) {
            values.remove(name)
        }
    }

    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val strings = Strings()
    private val kept = key()
    private val secrets = EncryptedSecrets(strings) { kept }

    @Test
    fun aTokenComesBackAndIsNotKeptAsItself() {
        secrets.write("account-1", "made-up-token")
        assertEquals("made-up-token", secrets.read("account-1"))
        assertEquals("made-up-token", EncryptedSecrets(strings) { kept }.read("account-1"))
        assertFalse(strings.values.getValue("account-1").contains("made-up-token"))
    }

    @Test
    fun eachWriteIsSealedAnew() {
        secrets.write("account-1", "made-up-token")
        val first = strings.values.getValue("account-1")
        secrets.write("account-1", "made-up-token")
        assertNotEquals(first, strings.values.getValue("account-1"))
    }

    @Test
    fun aDeletedOrUnknownTokenIsNotThere() {
        secrets.write("account-1", "made-up-token")
        secrets.delete("account-1")
        assertNull(secrets.read("account-1"))
        assertNull(secrets.read("account-2"))
    }

    @Test
    fun anotherKeyAnotherAccountOrDamageReadsNothing() {
        secrets.write("account-1", "made-up-token")
        val other = key()
        assertNull(EncryptedSecrets(strings) { other }.read("account-1"))
        strings.values["account-2"] = strings.values.getValue("account-1")
        assertNull(secrets.read("account-2"))
        strings.values["account-1"] = "not what was written"
        assertNull(secrets.read("account-1"))
    }

    @Test
    fun aTokenThatCannotBeWrittenSaysSo() {
        strings.writable = false
        assertThrows(IOException::class.java) { secrets.write("account-1", "made-up-token") }
    }
}
