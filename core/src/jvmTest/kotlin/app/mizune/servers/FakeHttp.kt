package app.mizune.servers

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** A server on this computer that answers as [handle] says and remembers what it was asked. */
class FakeHttp(private val handle: (Request) -> Reply) : AutoCloseable {
    class Request(
        val method: String,
        val path: String,
        val query: String,
        val headers: Map<String, String>,
        val body: String,
    )

    class Reply(
        val status: Int = 200,
        val body: ByteArray = ByteArray(0),
        val headers: Map<String, String> = emptyMap(),
    ) {
        constructor(json: String, status: Int = 200) :
            this(status, json.toByteArray(), mapOf("Content-Type" to "application/json"))
    }

    val requests = CopyOnWriteArrayList<Request>()
    private val executor = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val address get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = executor
        server.createContext("/") { exchange -> answer(exchange) }
        server.start()
    }

    private fun answer(exchange: HttpExchange) {
        val request = Request(
            exchange.requestMethod,
            exchange.requestURI.rawPath,
            exchange.requestURI.rawQuery.orEmpty(),
            exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() },
            exchange.requestBody.readBytes().toString(Charsets.UTF_8),
        )
        requests += request
        val reply = handle(request)
        reply.headers.forEach { (name, value) -> exchange.responseHeaders.set(name, value) }
        if (request.method == "HEAD") {
            exchange.responseHeaders.set("Content-Length", reply.body.size.toString())
            exchange.sendResponseHeaders(reply.status, -1)
        } else {
            exchange.sendResponseHeaders(reply.status, if (reply.body.isEmpty()) -1 else reply.body.size.toLong())
            if (reply.body.isNotEmpty()) exchange.responseBody.write(reply.body)
        }
        exchange.close()
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    companion object {
        /** An address nothing is listening on. */
        fun deadAddress(): String = ServerSocket(0).use { "http://127.0.0.1:${it.localPort}" }
    }
}
