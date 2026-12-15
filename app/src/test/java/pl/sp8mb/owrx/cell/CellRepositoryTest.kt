package pl.sp8mb.owrx.cell

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.sp8mb.owrx.session.AudioPipeline
import pl.sp8mb.owrx.session.OwrxSession
import pl.sp8mb.owrx.tetra.LogColor

class CellRepositoryTest {
    private val r = CellRepository(OwrxSession(OkHttpClient(), AudioPipeline(null, null)))
    private fun feed(json: String) = r.handle(Json.parseToJsonElement(json).jsonObject)
    private fun rows(t: CellTech) = r.state(t).value.rows.associate { it.label to it.lines.joinToString("|") { l -> l.text } }

    @Test
    fun `lte cell partial then full`() {
        feed("""{"protocol":"LTE","type":"cell","found":true,"partial":true,"freq":423700000,"ts":1.5,"pci":71,"nid1":23,"nid2":2,"cfo_hz":-120,"pss_score":9.1}""")
        assertEquals("423.7 MHz · PCI 71", r.state(CellTech.LTE).value.headline)
        feed(
            """{"protocol":"LTE","type":"cell","found":true,"freq":423700000,"ts":2.5,"pci":71,"nid1":23,"nid2":2,"cfo_hz":-120,
            "pss_score":9.1,"took_s":3.2,"bw_mhz":1.4,"mib":{"prb":6,"ports":2},
            "sib1":{"plmn":["260-01"],"reserved":false,"cell_id":28211201,"enb_id":110200,"sector":1,"tac":5,"tdd":false,"barred":true,"csg":false,"band":87,"earfcn":70000},
            "sib2":{"ref_signal_power":18,"ul":{"dl_mhz":413.7},"ac_barring":false},
            "lte_neighbours":[{"band":20,"dl_mhz":796.0,"earfcn":6200,"priority":5}],"serving_priority":7,
            "gsm_neighbours":[{"arfcns":[1,2,3],"band":"GSM 900","dl_mhz":[935.2,935.6]},{"arfcns":[],"band":"GSM 1800","dl_mhz":null}]}"""
        )
        val s = r.state(CellTech.LTE).value
        assertEquals(1, s.history.size)
        assertEquals("Plus · 423.7 MHz · PCI 71", s.headline)
        val m = rows(CellTech.LTE)
        assertEquals("260-01 Plus", m["Sieć (PLMN)"])
        assertEquals("28211201 (eNB 110200 / sektor 1)", m["Cell ID"])
        assertEquals("FDD|ZABLOKOWANA", m["Tryb"])
        assertEquals("RS 18 dBm · UL 413.7 MHz", m["SIB2"])
        assertEquals("B20 796.0 MHz · EARFCN 6200 · prio 5|ta komórka: prio 7", m["Sąsiedzi LTE"])
        assertEquals("GSM 900 935.2–935.6 MHz · 3 ARFCN|GSM 1800 · 0 ARFCN", m["GSM"])
    }

    @Test
    fun `gsm cell with alerts and arfcn ranges`() {
        feed(
            """{"protocol":"GSM","type":"cell","found":true,"freq":947000000,"arfcn":60,"band":"GSM 900","ts":1,"took_s":2,
            "plmn":"260-03","ci":255,"lac":4096,"bsic":{"ncc":3,"bcc":5,"value":29},"db_cells":12,
            "alerts":[{"level":"warn","text":"a"},{"level":"warn","text":"b"},{"level":"info","text":"c"}],
            "gsm_neighbours":[{"arfcn":2},{"arfcn":3},{"arfcn":4},{"arfcn":14},{"arfcn":600}],"si":["SI1","SI3"]}"""
        )
        val s = r.state(CellTech.GSM).value
        assertEquals(2, s.history.single().warns)
        assertEquals("Orange · 947.0 MHz · ARFCN 60 · CI 255", s.headline)
        val m = rows(CellTech.GSM)
        assertEquals("255 (0xff)", m["CI"])
        assertEquals("3-5", m["BSIC"])
        assertEquals("900: 2–4, 14|1800: 600", m["Sąsiedzi GSM"])
        assertTrue(m.getValue("Ocena").startsWith("⚠ PODEJRZANA"))
        assertEquals(LogColor.RED, s.rows.first { it.label == "Ocena" }.lines[0].color)
    }

    @Test
    fun `not found clears the table but keeps history`() {
        feed("""{"protocol":"GSM","type":"cell","found":true,"freq":947000000,"arfcn":60,"ci":1,"ts":1}""")
        feed("""{"protocol":"GSM","type":"status","state":"analyzing","freq":948000000}""")
        assertTrue(r.state(CellTech.GSM).value.stale)
        feed("""{"protocol":"GSM","type":"cell","found":false,"freq":948000000,"reason":"brak FCCH","ts":2}""")
        val s = r.state(CellTech.GSM).value
        assertTrue(s.rows.isEmpty() && s.status.endsWith("948.0 MHz: brak FCCH"))
        assertEquals(1, s.history.size)
    }
}
