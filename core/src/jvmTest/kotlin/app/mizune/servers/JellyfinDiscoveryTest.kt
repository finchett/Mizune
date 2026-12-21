package app.mizune.servers

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class JellyfinDiscoveryTest {
    @Test
    fun collectsEachServerOnce() {
        val local = InetAddress.getByName("127.0.0.1")
        DatagramSocket(0, local).use { fake ->
            var question = ""
            val answering = thread {
                val packet = DatagramPacket(ByteArray(1024), 1024)
                fake.receive(packet)
                question = String(packet.data, 0, packet.length)
                val one = """{"Address":"http://192.0.2.1:8096/","Id":"one","Name":"Home server"}"""
                val two = """{"Address":"http://192.0.2.2:8096","Id":"two","Name":"Other server"}"""
                for (reply in listOf(one, "not JSON", one, two)) {
                    val bytes = reply.toByteArray()
                    fake.send(DatagramPacket(bytes, bytes.size, packet.socketAddress))
                }
            }
            val found = JellyfinDiscovery.find(millis = 500, port = fake.localPort, targets = listOf(local))
            answering.join(2_000)
            assertEquals("who is JellyfinServer?", question)
            assertEquals(
                listOf(
                    DiscoveredServer("one", "Home server", "http://192.0.2.1:8096"),
                    DiscoveredServer("two", "Other server", "http://192.0.2.2:8096"),
                ),
                found,
            )
        }
    }
}
