package pl.sp8mb.owrx.session

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class OwrxSessionReconnectTest {

    /** Minimalny serwer WebSocket: przyjmuje upgrade i milczy. */
    private class Server : AutoCloseable {
        val accepted = AtomicInteger()
        private val socket = ServerSocket(0)
        val url = "ws://127.0.0.1:${socket.localPort}/ws/"

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val c = try { socket.accept() } catch (e: Exception) { break }
                    accepted.incrementAndGet()
                    thread(isDaemon = true) {
                        try {
                            val r = c.getInputStream().bufferedReader()
                            var key = ""
                            while (true) {
                                val l = r.readLine()
                                if (l.isNullOrEmpty()) break
                                if (l.startsWith("Sec-WebSocket-Key:", true)) key = l.substringAfter(':').trim()
                            }
                            val sha = MessageDigest.getInstance("SHA-1")
                                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray())
                            c.getOutputStream().write(
                                ("HTTP/1.1 101 x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                                    "Sec-WebSocket-Accept: ${Base64.getEncoder().encodeToString(sha)}\r\n\r\n").toByteArray()
                            )
                            while (r.read() >= 0) { /* czekaj na zamknięcie */ }
                        } catch (e: Exception) { /* klient zerwał */ }
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    private fun session() = OwrxSession(OkHttpClient(), AudioPipeline(null, null))

    @Test
    fun `network callbacks do not tear down a connection in progress`() = Server().use { srv ->
        val s = session()
        s.connect(srv.url)
        repeat(3) { s.kickReconnect(); Thread.sleep(50) }   // onAvailable dla Wi-Fi, LTE, VPN
        Thread.sleep(1500)
        assertEquals(1, srv.accepted.get())
        assertTrue(s.connectionState.value is OwrxSession.ConnectionState.Connecting)
        s.disconnect()
    }

    @Test
    fun `replacing a live socket never schedules a reconnect`() = Server().use { srv ->
        val s = session()
        repeat(10) { s.connect(srv.url); Thread.sleep(60) }
        Thread.sleep(2500)
        assertTrue("połączeń: ${srv.accepted.get()}", srv.accepted.get() <= 10)
        assertTrue(s.connectionState.value is OwrxSession.ConnectionState.Connecting)
        s.disconnect()
    }

    @Test
    fun `failure reason is reported`() {
        val port = ServerSocket(0).use { it.localPort }
        val s = session()
        s.connect("ws://127.0.0.1:$port/ws/")
        Thread.sleep(500)
        val st = s.connectionState.value as OwrxSession.ConnectionState.Reconnecting
        assertEquals("nie można się połączyć z serwerem", st.reason)
        s.disconnect()
    }
}
