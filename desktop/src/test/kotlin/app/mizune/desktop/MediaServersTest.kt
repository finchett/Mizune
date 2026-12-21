package app.mizune.desktop

import app.mizune.servers.MemoryServerSecrets
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerSecrets
import app.mizune.servers.ServerStatus
import app.mizune.ui.MediaServers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.prefs.Preferences

class MediaServersTest {
    private val node = "app/mizune-test-servers"
    private val settings = run {
        Preferences.userRoot().node(node).removeNode()
        Settings(node)
    }
    private val secrets = MemoryServerSecrets()
    private val jellyfin = FakeJellyfin()
    private val servers = MediaServers(settings, secrets, APP_VERSION, { "Test computer" }, discover = { emptyList() }, openPage = {})

    @After
    fun tidy() {
        jellyfin.stop()
        Preferences.userRoot().node(node).removeNode()
    }

    private fun account(id: String = "one", userId: String = "user-1") =
        ServerAccount(id, ServerKind.Jellyfin, "Home server", "server-1", listOf(jellyfin.url), userId, "aki")

    @Test
    fun accountsAreKeptWithoutTheirTokens() {
        servers.add(account(), "secret-token")
        assertEquals(listOf(account()), Settings(node).serverAccounts)
        val prefs = Preferences.userRoot().node(node)
        assertTrue(prefs.keys().none { "secret-token" in prefs.get(it, "") })
        assertEquals("secret-token", secrets.read("one"))

        assertEquals(settings.serverDeviceId, Settings(node).serverDeviceId)
        assertNotEquals(settings.installId, settings.serverDeviceId)

        assertFalse(settings.serverShowsMixed("one"))
        settings.setServerShowsMixed("one", true)
        assertTrue(Settings(node).serverShowsMixed("one"))
        servers.remove(account())
        assertFalse(Settings(node).serverShowsMixed("one"))
    }

    @Test
    fun theSameUserOnTheSameServerKeepsItsId() {
        servers.add(account(), "first")
        assertEquals("one", servers.add(account("two"), "second").id)
        assertEquals(listOf("one"), servers.accounts.map { it.id })
        assertEquals("second", secrets.read("one"))
        servers.add(account("three", userId = "user-2"), "third")
        assertEquals(listOf("one", "three"), servers.accounts.map { it.id })
    }

    @Test
    fun checkingSaysHowEachServerIs() {
        servers.add(account(), "token")
        val away = account("away", userId = "user-2").copy(serverId = "server-2", addresses = listOf("http://127.0.0.1:1"))
        servers.add(away, "token")
        servers.check()
        assertEquals(ServerStatus.Ok, servers.status(account()))
        assertEquals(ServerStatus.Unreachable, servers.status(away))
        jellyfin.signedOut = true
        servers.check()
        assertEquals(ServerStatus.SignedOut, servers.status(account()))
        assertFalse(servers.hasNoToken(account()))
    }

    @Test
    fun signingOutForgetsTheTokenAndKeepsTheAccount() {
        servers.add(account(), "token")
        assertNotNull(servers.server(account()))
        servers.signOut(account())
        assertTrue("POST /Sessions/Logout" in jellyfin.requests)
        assertNull(secrets.read("one"))
        assertNull(servers.server(account()))
        assertEquals(ServerStatus.SignedOut, servers.status(account()))
        assertTrue(servers.hasNoToken(account()))
        servers.check()
        assertEquals(ServerStatus.SignedOut, servers.status(account()))
        assertEquals(listOf(account()), servers.accounts)
        // as at a later launch, with only what was kept
        val later = MediaServers(settings, secrets, APP_VERSION, { "Test computer" }, discover = { emptyList() }, openPage = {})
        later.check()
        assertTrue(later.hasNoToken(account()))
        servers.add(account(), "another")
        assertFalse(servers.hasNoToken(account()))
    }

    @Test
    fun removingTakesTheAccountAndItsToken() {
        servers.add(account(), "token")
        servers.remove(account())
        assertNull(secrets.read("one"))
        assertEquals(emptyList<ServerAccount>(), Settings(node).serverAccounts)
        assertNull(servers.status(account()))
        assertNull(servers.server(account()))
    }

    @Test
    fun aTokenThatCannotBeKeptAddsNothing() {
        val failing = object : ServerSecrets by MemoryServerSecrets() {
            override fun write(accountId: String, token: String) = throw java.io.IOException("locked")
        }
        val servers = MediaServers(settings, failing, APP_VERSION, { "Test computer" }, openPage = {})
        runCatching { servers.add(account(), "token") }
        assertEquals(emptyList<ServerAccount>(), servers.accounts)
    }
}
