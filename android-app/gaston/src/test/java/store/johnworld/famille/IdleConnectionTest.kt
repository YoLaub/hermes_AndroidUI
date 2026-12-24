package store.johnworld.famille

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Test
import store.johnworld.famille.relay.GastonApi

/** Seen on a phone: the relay hangs up after 5 s without a request, and the next gesture then failed. */
class IdleConnectionTest {
    @Test fun `a gesture after a pause does not fall on a connection the relay has closed`() {
        ServerSocket(0, 10, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                while (true) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { socket.use(::answerUntilIdle) }
                }
            }
            val api = GastonApi("http://127.0.0.1:${server.localPort}", "t")
            assertEquals(emptyList<Any>(), api.proposals())
            Thread.sleep(5_300)
            assertEquals(emptyList<Any>(), api.proposals())
        }
    }

    private fun answerUntilIdle(socket: Socket) {
        socket.soTimeout = 5_000
        val lines = socket.getInputStream().bufferedReader()
        try {
            while (true) {
                while ((lines.readLine() ?: return).isNotEmpty()) Unit
                socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n[]".toByteArray())
            }
        } catch (_: IOException) {
            socket.setSoLinger(true, 0)
        }
    }
}
