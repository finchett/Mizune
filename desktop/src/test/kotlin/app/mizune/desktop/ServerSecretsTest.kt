package app.mizune.desktop

import app.mizune.servers.MemoryServerSecrets
import app.mizune.servers.ServerSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

class ServerSecretsTest {
    private val dir = Files.createTempDirectory("mizune-secrets").toFile()
    private val file = File(dir, "servers.secret")

    private class FakeKeyring : Keyring {
        val tokens = mutableMapOf<String, String>()
        var broken = false
        private fun check() {
            if (broken) throw IOException("no keyring")
        }
        override fun lookup(accountId: String): String? = check().let { tokens[accountId] }
        override fun store(accountId: String, token: String) = check().let { tokens[accountId] = token }
        override fun clear(accountId: String) {
            check()
            tokens.remove(accountId)
        }
    }

    private fun roundTrip(secrets: ServerSecrets) {
        assertNull(secrets.read("one"))
        secrets.write("one", "first")
        secrets.write("two", "other")
        assertEquals("first", secrets.read("one"))
        secrets.write("one", "second")
        assertEquals("second", secrets.read("one"))
        secrets.delete("one")
        assertNull(secrets.read("one"))
        assertEquals("other", secrets.read("two"))
        secrets.delete("two")
        secrets.delete("two")
        assertNull(secrets.read("two"))
    }

    @Test
    fun inMemory() = roundTrip(MemoryServerSecrets())

    @Test
    fun inTheKeyringWithNoFile() {
        val keyring = FakeKeyring()
        val secrets = LinuxServerSecrets(file) { keyring }
        roundTrip(secrets)
        secrets.write("one", "kept")
        assertFalse(secrets.keptInFile)
        assertFalse(file.exists())
    }

    @Test
    fun inAnOwnerOnlyFileWithoutLibsecret() {
        roundTrip(LinuxServerSecrets(file) { null })
        assertFalse("nothing left to keep", file.exists())
        val secrets = LinuxServerSecrets(file) { null }
        secrets.write("one", "kept")
        assertTrue(secrets.keptInFile)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        assertEquals("kept", LinuxServerSecrets(file) { null }.read("one"))
    }

    @Test
    fun aKeyringThatFailsFallsBackAndTakesOverAgain() {
        val keyring = FakeKeyring()
        val secrets = LinuxServerSecrets(file) { keyring }
        secrets.write("one", "old")
        keyring.broken = true
        secrets.write("one", "new")
        assertTrue(secrets.keptInFile)
        keyring.broken = false
        assertEquals("the file's is the newer", "new", secrets.read("one"))
        secrets.write("one", "newest")
        assertFalse(secrets.keptInFile)
        assertEquals("newest", secrets.read("one"))
    }

    @Test
    fun nativeStructuresAreTheSizeTheSystemsExpect() {
        assumeTrue(com.sun.jna.Native.POINTER_SIZE == 8)
        assertEquals(80, WindowsCredentialSecrets.Credential().size())
        assertEquals(16, LibSecretKeyring.Attribute().size())
        assertEquals(592, LibSecretKeyring.Schema().size())
    }

    /** Writes to this computer's real keychain, under a name of its own, only when asked to. */
    @Test
    fun theSystemsOwnStore() {
        assumeTrue(System.getenv("MIZUNE_TEST_KEYCHAIN") == "1")
        val service = "app.mizune.test.${UUID.randomUUID()}"
        println("keychain test service: $service")
        val secrets = when {
            isMac -> MacKeychainSecrets(service)
            isWindows -> WindowsCredentialSecrets("$service/")
            // libsecret's schema has no service name, so the accounts are what's thrown away
            else -> LinuxServerSecrets(file)
        }
        val account = UUID.randomUUID().toString()
        try {
            assertNull(secrets.read(account))
            secrets.write(account, "first")
            assertEquals("first", secrets.read(account))
            secrets.write(account, "a longer second token")
            assertEquals("a longer second token", secrets.read(account))
        } finally {
            secrets.delete(account)
        }
        assertNull(secrets.read(account))
        assertFalse("used the keyring, not the file", secrets.keptInFile)
    }
}
