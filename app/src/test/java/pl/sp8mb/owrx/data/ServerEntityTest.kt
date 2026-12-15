package pl.sp8mb.owrx.data

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.sp8mb.owrx.data.db.ServerEntity

class ServerEntityTest {
    private fun check(address: String, ws: String, http: String) {
        val s = ServerEntity(name = "x", address = address)
        assertEquals(ws, s.wsUrl())
        assertEquals(http, s.httpUrl())
    }

    @Test
    fun `user typed addresses`() {
        val ws = "ws://sdr-hahnenkamm.de:8072/ws/"
        val http = "http://sdr-hahnenkamm.de:8072"
        for (a in listOf(
            "http://sdr-hahnenkamm.de:8072", "http://sdr-hahnenkamm.de:8072/", "Http://sdr-hahnenkamm.de:8072 ",
            "sdr-hahnenkamm.de:8072", "ws://sdr-hahnenkamm.de:8072", "ws://sdr-hahnenkamm.de:8072/ws/",
            "http://sdr-hahnenkamm.de:8072/#freq=145500000,mod=nfm",
        )) check(a, ws, http)
        check("http://sdr-2m.db0zrb.ampr.org", "ws://sdr-2m.db0zrb.ampr.org/ws/", "http://sdr-2m.db0zrb.ampr.org")
        check("sdr-2m.db0zrb.ampr.org", "ws://sdr-2m.db0zrb.ampr.org/ws/", "http://sdr-2m.db0zrb.ampr.org")
        check("192.168.1.5", "ws://192.168.1.5/ws/", "http://192.168.1.5")
        check("sdr.example.org", "wss://sdr.example.org/ws/", "https://sdr.example.org")
        check("host:443", "wss://host:443/ws/", "https://host:443")
        check("https://example.org/owrx/", "wss://example.org/owrx/ws/", "https://example.org/owrx")
    }
}
