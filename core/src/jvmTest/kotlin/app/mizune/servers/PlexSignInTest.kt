package app.mizune.servers

import app.mizune.servers.FakeHttp.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexSignInTest {
    private val client = ClientInfo("1.2", "Test laptop", "device 1")

    private fun withPlexTv(handle: (FakeHttp.Request) -> Reply, test: (PlexSignIn, FakeHttp) -> Unit) {
        FakeHttp(handle).use { fake ->
            test(PlexSignIn(client, fake.address), fake)
            assertTrue(fake.requests.none { it.query.lowercase().contains("token") })
        }
    }

    @Test
    fun startsAPinAndWaitsForTheToken() {
        var approved = false
        withPlexTv({ request ->
            when {
                request.method == "POST" -> Reply("""{"id":123,"code":"ab+cd","authToken":null}""", 201)
                approved -> Reply("""{"id":123,"code":"ab+cd","expiresIn":100,"authToken":"account-token"}""")
                else -> Reply("""{"id":123,"code":"ab+cd","expiresIn":100,"authToken":null}""")
            }
        }) { signIn, fake ->
            val pin = signIn.start()
            assertEquals(PlexPin("123", "ab+cd"), pin)
            assertEquals(
                "https://app.plex.tv/auth#?clientID=device%201&code=ab%2Bcd&context%5Bdevice%5D%5Bproduct%5D=Mizune",
                signIn.authUrl(pin),
            )
            assertNull(signIn.poll(pin))
            approved = true
            assertEquals("account-token", signIn.poll(pin))
            val start = fake.requests[0]
            assertEquals("/api/v2/pins", start.path)
            assertEquals("strong=true", start.query)
            assertEquals("Mizune", start.headers["x-plex-product"])
            assertEquals("1.2", start.headers["x-plex-version"])
            assertEquals("device 1", start.headers["x-plex-client-identifier"])
            assertEquals("Test laptop", start.headers["x-plex-device-name"])
            assertEquals("application/json", start.headers["accept"])
            assertNull(start.headers["x-plex-token"])
            assertEquals("/api/v2/pins/123", fake.requests[1].path)
        }
    }

    @Test
    fun saysWhenThePinHasExpired() {
        withPlexTv({ Reply("""{"errors":[{"code":1020,"message":"Code not found or expired"}]}""", 404) }) { signIn, _ ->
            assertThrows(ServerError::class.java) { signIn.poll(PlexPin("1", "c")) }
        }
        withPlexTv({ Reply("""{"id":1,"expiresIn":0,"authToken":null}""") }) { signIn, _ ->
            assertThrows(ServerError::class.java) { signIn.poll(PlexPin("1", "c")) }
        }
    }

    @Test
    fun readsTheUser() {
        withPlexTv({ Reply("""{"id":7,"username":"","title":"Sample"}""") }) { signIn, fake ->
            assertEquals(PlexUser("7", "Sample"), signIn.user("account-token"))
            assertEquals("/api/v2/user", fake.requests[0].path)
            assertEquals("account-token", fake.requests[0].headers["x-plex-token"])
        }
        withPlexTv({ Reply(401) }) { signIn, _ ->
            assertThrows(ServerSignedOut::class.java) { signIn.user("old") }
        }
        withPlexTv({ Reply("""{"errors":[{"message":"Plex is having trouble"}]}""", 500) }) { signIn, _ ->
            assertEquals("Plex is having trouble", assertThrows(ServerError::class.java) { signIn.user("t") }.message)
        }
    }

    @Test
    fun listsServersAndOrdersTheirAddresses() = withPlexTv({
        Reply(
            """[
            {"name":"Home server","provides":"server","clientIdentifier":"machine-1","accessToken":"server-token","owned":true,
             "connections":[
              {"uri":"https://relay.test:8443","local":false,"relay":true,"protocol":"https"},
              {"uri":"https://remote.test:32400","local":false,"relay":false,"protocol":"https"},
              {"uri":"http://local.test:32400","local":true,"relay":false,"protocol":"http"},
              {"uri":"https://local.test:32400","local":true,"relay":false,"protocol":"https"}]},
            {"name":"A player","provides":"player,controller","clientIdentifier":"machine-2","accessToken":"x","connections":[]},
            {"name":"Nowhere","provides":"server","clientIdentifier":"machine-3","accessToken":"y","connections":[]}]""",
        )
    }) { signIn, fake ->
        val server = signIn.servers("account-token").single()
        assertEquals("/api/v2/resources", fake.requests[0].path)
        assertEquals("includeHttps=1&includeRelay=1&includeIPv6=1", fake.requests[0].query)
        assertEquals("server-token", server.accessToken)
        assertTrue(server.owned)
        val account = signIn.account(server, PlexUser("7", "Sample"))
        assertEquals(ServerKind.Plex, account.kind)
        assertEquals("machine-1", account.serverId)
        assertEquals("Home server", account.name)
        assertEquals("7", account.userId)
        assertEquals(
            listOf(
                "https://local.test:32400", "http://local.test:32400",
                "https://remote.test:32400", "https://relay.test:8443",
            ),
            account.addresses,
        )
    }

    @Test
    fun sendsOnlyAsciiInHeaders() {
        FakeHttp({ Reply("""{"id":1,"code":"c"}""") }).use { fake ->
            PlexSignIn(ClientInfo("1.2", "Zoë\u2019s ノート", "d"), fake.address).start()
            assertEquals("Zoe's", fake.requests[0].headers["x-plex-device-name"])
        }
    }
}
