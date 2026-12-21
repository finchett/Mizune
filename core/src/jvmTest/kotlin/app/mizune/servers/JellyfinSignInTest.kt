package app.mizune.servers

import app.mizune.servers.FakeHttp.Reply
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinSignInTest {
    private val signIn = JellyfinSignIn(ClientInfo("1.2", "Test laptop", "device-1"))
    private val info = """{"ServerName":"Home server","Id":"server-1","Version":"10.11.0"}"""
    private val token = """{"AccessToken":"secret-token","ServerId":"server-1","User":{"Id":"user-1","Name":"sample"}}"""
    private var approved = false

    private fun server() = FakeHttp { request ->
        when (request.path) {
            "/System/Info/Public" -> Reply(info)
            "/Users/AuthenticateByName" ->
                if (JSONObject(request.body).getString("Pw") == "right") Reply(token) else Reply("Invalid username or password", 401)
            "/QuickConnect/Enabled" -> Reply("true")
            "/QuickConnect/Initiate" -> Reply("""{"Code":"123456","Secret":"abc","Authenticated":false}""")
            "/QuickConnect/Connect" -> Reply("""{"Authenticated":$approved}""")
            "/Users/AuthenticateWithQuickConnect" -> Reply(token)
            else -> Reply(404)
        }
    }

    @Test
    fun signsInWithAPassword() = server().use { server ->
        val result = signIn.signIn(server.address + "/web/", "sample", "right")
        assertEquals("secret-token", result.token)
        val account = result.account
        assertEquals(ServerKind.Jellyfin, account.kind)
        assertEquals("Home server", account.name)
        assertEquals("server-1", account.serverId)
        assertEquals(listOf(server.address), account.addresses)
        assertEquals("user-1", account.userId)
        assertEquals("sample", account.userName)
        assertFalse(account.toJson().toString().contains("secret-token"))

        val sent = server.requests.last()
        assertEquals("sample", JSONObject(sent.body).getString("Username"))
        assertEquals(
            "MediaBrowser Client=\"Mizune\", Device=\"Test%20laptop\", DeviceId=\"device-1\", Version=\"1.2\"",
            sent.headers["authorization"],
        )
        assertTrue(server.requests.all { request -> request.headers.keys.none { it.startsWith("x-emby") } })
    }

    @Test
    fun tellsAWrongPasswordFromAnUnreachableServer() {
        server().use { server ->
            val refused = assertThrows(ServerSignedOut::class.java) { signIn.signIn(server.address, "sample", "wrong") }
            assertEquals("Wrong user name or password", refused.message)
        }
        assertThrows(ServerUnreachable::class.java) { signIn.signIn(FakeHttp.deadAddress(), "sample", "right") }
    }

    @Test
    fun doesQuickConnect() = server().use { server ->
        val address = signIn.publicInfo(server.address).address
        assertTrue(signIn.quickConnectEnabled(address))
        val request = signIn.quickConnectStart(address)
        assertEquals("123456", request.code)
        assertFalse(signIn.quickConnectPoll(address, request.secret))
        approved = true
        assertTrue(signIn.quickConnectPoll(address, request.secret))
        assertEquals("secret=abc", server.requests.last().query)
        assertEquals("secret-token", signIn.quickConnectFinish(address, request.secret).token)
        assertEquals("abc", JSONObject(server.requests.last().body).getString("Secret"))
    }

    @Test
    fun followsARedirectBeforeSendingThePassword() = server().use { server ->
        FakeHttp { Reply(301, headers = mapOf("Location" to server.address + it.path)) }.use { old ->
            val result = signIn.signIn(old.address, "sample", "right")
            assertEquals(listOf(server.address), result.account.addresses)
            assertTrue(old.requests.none { it.method == "POST" })
        }
    }

    @Test
    fun saysWhenTheAddressIsntJellyfin() {
        FakeHttp { Reply("<html></html>") }.use { server ->
            assertThrows(ServerError::class.java) { signIn.publicInfo(server.address) }
        }
    }

    @Test
    fun normalisesAddresses() {
        assertEquals("http://nas:8096", JellyfinSignIn.normalise(" nas:8096/ "))
        assertEquals("https://example.test/jellyfin", JellyfinSignIn.normalise("https://example.test/jellyfin/web/"))
        assertEquals("http://nas:8096", JellyfinSignIn.normalise("http://nas:8096/web/index.html#/home.html"))
    }
}
