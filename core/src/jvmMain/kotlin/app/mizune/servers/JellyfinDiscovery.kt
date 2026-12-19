package app.mizune.servers

import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/** A server that answered on the local network. */
data class DiscoveredServer(val id: String, val name: String, val address: String)

/** Finds Jellyfin servers on the same network. It doesn't cross subnets, so typing an address must stay possible. */
object JellyfinDiscovery {
    const val PORT = 7359

    /** Asks, then collects answers for [millis]. Empty when there are none or the network won't allow asking. */
    fun find(
        millis: Long = 2_000,
        port: Int = PORT,
        targets: List<InetAddress> = broadcastAddresses(),
    ): List<DiscoveredServer> {
        val found = LinkedHashMap<String, DiscoveredServer>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val question = "who is JellyfinServer?".toByteArray()
                for (target in targets) {
                    // one interface refusing mustn't stop the others being asked
                    try {
                        socket.send(DatagramPacket(question, question.size, target, port))
                    } catch (_: IOException) {
                    }
                }
                val end = System.nanoTime() + millis * 1_000_000
                val buffer = ByteArray(4096)
                while (true) {
                    val left = (end - System.nanoTime()) / 1_000_000
                    if (left <= 0) break
                    socket.soTimeout = left.toInt().coerceAtLeast(1)
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    val server = parse(String(packet.data, 0, packet.length, Charsets.UTF_8)) ?: continue
                    if (server.id !in found) found[server.id] = server
                }
            }
        } catch (_: IOException) {
        }
        return found.values.toList()
    }

    private fun parse(reply: String): DiscoveredServer? {
        val json = runCatching { JSONObject(reply) }.getOrNull() ?: return null
        val id = json.string("Id") ?: return null
        val address = json.string("Address") ?: return null
        return DiscoveredServer(id, json.string("Name") ?: "Jellyfin", JellyfinSignIn.normalise(address))
    }

    /** The general broadcast address and each network's own, since the former only leaves by one of them. */
    private fun broadcastAddresses(): List<InetAddress> {
        val each = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses.asSequence() }
                .mapNotNull { it.broadcast }
                .toList()
        }.getOrDefault(emptyList())
        return (listOf(InetAddress.getByName("255.255.255.255")) + each).distinct()
    }
}
