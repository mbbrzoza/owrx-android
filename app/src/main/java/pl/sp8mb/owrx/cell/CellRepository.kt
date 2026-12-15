package pl.sp8mb.owrx.cell

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import pl.sp8mb.owrx.session.OwrxSession
import pl.sp8mb.owrx.tetra.LogColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** [mod] = nazwa trybu na serwerze; meta przychodzi z protocol = [name]. */
enum class CellTech(val mod: String, private val downlinkMhz: List<ClosedFloatingPointRange<Double>>) {
    // zgrubnie: pasma komórkowe w dół; LTE 420–470 MHz pominięte, bo to głównie TETRA/PMR
    LTE("lte", listOf(617.0..960.0, 1427.0..1518.0, 1805.0..1995.0, 2110.0..2200.0, 2300.0..2690.0, 3400.0..3800.0)),
    GSM("gsm", listOf(460.4..467.6, 488.8..496.0, 869.0..894.0, 917.0..960.0, 1805.0..1880.0, 1930.0..1990.0));

    /** Czy w paśmie o danym środku i szerokości można spodziewać się tej techniki. */
    fun fits(centerHz: Long, rate: Int = 0): Boolean {
        val lo = (centerHz - rate / 2) / 1e6
        val hi = (centerHz + rate / 2) / 1e6
        return downlinkMhz.any { lo <= it.endInclusive && hi >= it.start }
    }

    companion object {
        fun ofMod(mod: String?): CellTech? = entries.firstOrNull { it.mod == mod }
    }
}

data class CellLine(val text: String, val color: LogColor = LogColor.NORMAL)

/** Wiersz tabeli: etykieta + jedna lub więcej linii wartości. */
data class CellRow(val label: String, val lines: List<CellLine>)

data class CellHistoryItem(
    val key: String,
    val freqHz: Long,
    val text: String,
    val operator: String?,
    val at: Long,
    val warns: Int = 0,
)

data class CellState(
    val status: String = "brak danych — włącz tryb i dotknij nośnej na wodospadzie",
    val statusColor: LogColor = LogColor.GRAY,
    /** trwa nowa analiza — [rows] są jeszcze z poprzedniej */
    val stale: Boolean = false,
    val headline: String? = null,
    val rows: List<CellRow> = emptyList(),
    val history: List<CellHistoryItem> = emptyList(),
)

/**
 * Panele identyfikacji komórek LTE i GSM — port lte_panel.js / gsm_panel.js
 * (meta z lte_decoder.py / gsm_decoder.py wtyczki OpenWebRX-Tetra-Plugin).
 */
@Singleton
class CellRepository @Inject constructor(session: OwrxSession) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val states = CellTech.entries.associateWith { MutableStateFlow(CellState()) }

    fun state(tech: CellTech): StateFlow<CellState> = states.getValue(tech).asStateFlow()

    init {
        scope.launch {
            session.metadata.collect {
                try {
                    handle(it)
                } catch (e: Exception) {
                    // nieznany wariant komunikatu nie może zatrzymać panelu
                    android.util.Log.w("CellRepository", "meta", e)
                }
            }
        }
    }

    fun clearHistory(tech: CellTech) {
        states.getValue(tech).let { it.value = it.value.copy(history = emptyList()) }
    }

    // exposed for unit tests
    fun handle(d: JsonObject) {
        val protocol = d.str("protocol") ?: return
        val tech = CellTech.entries.firstOrNull { it.name.equals(protocol, ignoreCase = true) } ?: return
        val flow = states.getValue(tech)
        when (d.str("type")) {
            "status" -> flow.value = onStatus(tech, d, flow.value)
            "cell" -> flow.value = onCell(tech, d, flow.value)
        }
    }

    private fun onStatus(tech: CellTech, d: JsonObject, s: CellState): CellState = when (val st = d.str("state")) {
        "started" -> {
            val limited = when (tech) {
                CellTech.LTE -> if (d.bool("pdsch")) null else "brak pdsch_ue: tylko PCI"
                CellTech.GSM -> if (d.bool("grgsm")) null else "brak gr-gsm: tylko CFO"
            }
            s.copy(
                status = "gotowy — dotknij nośnej ${tech.name}" + (limited?.let { " ($it)" } ?: ""),
                statusColor = if (limited != null) LogColor.YELLOW else LogColor.GRAY,
            )
        }
        "analyzing" -> s.copy(status = "analiza ${mhz(d.long("freq"))}…", statusColor = LogColor.GRAY, stale = true)
        "retune" -> s.copy(status = "przestrojono — nowa analiza", statusColor = LogColor.GRAY, stale = true)
        "error" -> s.copy(status = "błąd: ${d.str("error") ?: "?"}", statusColor = LogColor.RED)
        else -> s.copy(status = st ?: "?", statusColor = LogColor.GRAY)
    }

    private fun onCell(tech: CellTech, d: JsonObject, s: CellState): CellState {
        val at = d.num("ts")?.let { (it * 1000).toLong() } ?: System.currentTimeMillis()
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(at))
        val freq = d.long("freq") ?: 0L
        if (!d.bool("found")) {
            val why = when (tech) {
                CellTech.LTE -> "brak komórki LTE" + (d.str("pss_score")?.let { " (PSS $it×)" } ?: "")
                CellTech.GSM -> d.str("reason") ?: "brak komórki GSM"
            }
            return s.copy(
                status = "$time  ${mhz(freq)}: $why", statusColor = LogColor.YELLOW,
                stale = false, headline = null, rows = emptyList(),
            )
        }
        val partial = d.bool("partial")
        val (rows, item) = when (tech) {
            CellTech.LTE -> lteRows(d) to lteItem(d, freq, at)
            CellTech.GSM -> gsmRows(d) to gsmItem(d, freq, at)
        }
        val prev = s.history.firstOrNull { it.key == item.key }
        val merged = item.copy(operator = item.operator ?: prev?.operator)
        return s.copy(
            status = if (partial) "$time  PCI znaleziony, dekodowanie MIB/SIB…" else "$time  gotowe w ${d.str("took_s") ?: "?"} s",
            statusColor = LogColor.GREEN,
            stale = false,
            headline = listOfNotNull(merged.operator, mhz(freq), merged.text.ifEmpty { null }).joinToString(" · "),
            rows = rows,
            history = (listOf(merged) + s.history.filterNot { it.key == item.key }).take(MAX_HISTORY),
        )
    }

    // ── LTE ──

    private fun lteItem(d: JsonObject, freq: Long, at: Long): CellHistoryItem {
        val ops = d.obj("sib1")?.strings("plmn")?.joinToString("/") { OPERATORS[it] ?: it }
        return CellHistoryItem("$freq|${d.str("pci")}", freq, "PCI ${d.str("pci")}", ops?.ifEmpty { null }, at)
    }

    private fun lteRows(d: JsonObject): List<CellRow> = buildList {
        val s1 = d.obj("sib1")
        val mib = d.obj("mib")
        row("Częstotliwość", listOfNotNull(
            mhz(d.long("freq")),
            s1?.str("earfcn")?.let { "EARFCN $it" },
            s1?.str("band")?.let { "B$it" },
        ).joinToString(" · "))
        row("PCI", "${d.str("pci")} (${d.str("nid1")}·3+${d.str("nid2")})")
        if (s1 != null) {
            row("Sieć (PLMN)", s1.strings("plmn").joinToString(", ") { plmn(it) } +
                if (s1.bool("reserved")) " — zarezerwowana" else "")
            row("Cell ID", "${s1.str("cell_id")} (eNB ${s1.str("enb_id")} / sektor ${s1.str("sector")})")
            row("TAC", s1.str("tac"))
            rowLines("Tryb", listOfNotNull(
                CellLine(listOfNotNull(if (s1.bool("tdd")) "TDD" else "FDD", if (s1.bool("csg")) "CSG" else null).joinToString(" · ")),
                if (s1.bool("barred")) CellLine("ZABLOKOWANA", LogColor.RED) else null,
            ))
        }
        if (mib != null) {
            row("Kanał", "${d.str("bw_mhz") ?: "?"} MHz (${mib.str("prb")} PRB) · porty TX: ${mib.str("ports")}")
        }
        d.obj("sib2")?.let { s2 ->
            val parts = listOfNotNull(
                s2.str("ref_signal_power")?.let { "RS $it dBm" },
                s2.obj("ul")?.str("dl_mhz")?.let { "UL $it MHz" },
            )
            rowLines("SIB2", listOfNotNull(
                if (parts.isNotEmpty()) CellLine(parts.joinToString(" · ")) else null,
                if (s2.truthy("ac_barring")) CellLine("AC barring", LogColor.YELLOW) else null,
            ))
        }
        row("Odbiór", listOfNotNull(
            d.str("snr_db")?.let { "SNR ≈ $it dB" },
            d.str("cfo_hz")?.let { "CFO $it Hz" },
            d.str("pss_score")?.let { "PSS $it×" },
        ).joinToString(" · "))
        rowLines("Sąsiedzi LTE", d.objects("lte_neighbours").map { n ->
            CellLine(listOfNotNull(
                listOfNotNull(
                    n.str("band")?.let { "B$it" }, "${n.str("dl_mhz") ?: "?"} MHz", n.str("bw_mhz")?.let { "($it MHz)" },
                ).joinToString(" "),
                "EARFCN ${n.str("earfcn")}",
                n.str("priority")?.let { "prio $it" },
            ).joinToString(" · "))
        }.let { l ->
            val own = d.str("serving_priority")
            if (l.isNotEmpty() && own != null) l + CellLine("ta komórka: prio $own", LogColor.GRAY) else l
        })
        umtsRow(d)
        rowLines("GSM", d.objects("gsm_neighbours").map { n ->
            val range = n.strings("dl_mhz").takeIf { it.size == 2 }?.let { " ${it[0]}–${it[1]} MHz" } ?: ""
            CellLine("${n.str("band")}$range · ${(n["arfcns"] as? JsonArray)?.size ?: 0} ARFCN")
        })
        d.str("note")?.let { rowLines("Uwaga", listOf(CellLine(it, LogColor.YELLOW))) }
    }

    // ── GSM ──

    private fun warns(d: JsonObject) = d.objects("alerts").count { it.str("level") == "warn" }

    private fun gsmItem(d: JsonObject, freq: Long, at: Long): CellHistoryItem {
        val text = listOfNotNull(d.str("arfcn")?.let { "ARFCN $it" }, d.str("ci")?.let { "CI $it" }).joinToString(" · ")
        return CellHistoryItem(
            "${d.str("arfcn") ?: freq}|${d.str("ci")}", freq, text,
            d.str("plmn")?.let { OPERATORS[it] ?: it }, at, warns(d),
        )
    }

    private fun gsmRows(d: JsonObject): List<CellRow> = buildList {
        row("Częstotliwość", listOfNotNull(
            mhz(d.long("freq")), d.str("arfcn")?.let { "ARFCN $it" }, d.str("band"),
        ).joinToString(" · "))
        if (d["alerts"] is JsonArray) {
            val n = warns(d)
            val db = d.long("db_cells")?.takeIf { it > 0 }?.let { " (baza: $it kom.)" } ?: ""
            val head = when {
                n >= 2 -> CellLine("⚠ PODEJRZANA (możliwy IMSI-catcher)$db", LogColor.RED)
                n == 1 -> CellLine("⚠ uwaga$db", LogColor.YELLOW)
                else -> CellLine("✓ brak anomalii$db", LogColor.GREEN)
            }
            rowLines("Ocena", listOf(head) + d.objects("alerts").map {
                val warn = it.str("level") == "warn"
                CellLine((if (warn) "⚠ " else "ℹ ") + (it.str("text") ?: ""), if (warn) LogColor.YELLOW else LogColor.GRAY)
            })
        }
        d.obj("reselect")?.let { r ->
            if ((r.num("cro_db") ?: 0.0) != 0.0) {
                val to = r.str("temp_offset_db")?.takeIf { (r.num("temp_offset_db") ?: 0.0) != 0.0 }
                row("Reselekcja", "CRO ${r.str("cro_db")} dB" + (to?.let { " · TO $it dB / ${r.str("penalty_s")} s" } ?: ""))
            }
        }
        row("Sieć (PLMN)", d.str("plmn")?.let { plmn(it) })
        row("CI", d.long("ci")?.let { "$it (0x${it.toString(16)})" })
        row("LAC", d.long("lac")?.let { "$it (0x${it.toString(16)})" })
        row("BSIC", d.obj("bsic")?.let { "${it.str("ncc")}-${it.str("bcc")}" })
        d.obj("access")?.let { a ->
            val acc = a.strings("acc_barred")
            rowLines("Dostęp", listOfNotNull(
                if (a.bool("barred")) CellLine("ZABLOKOWANA", LogColor.RED) else null,
                if (a.bool("emergency_barred")) CellLine("alarmowe zablokowane", LogColor.YELLOW) else null,
                if (acc.isNotEmpty()) CellLine("AC zablokowane: ${acc.joinToString(",")}", LogColor.YELLOW) else null,
                CellLine(listOfNotNull(
                    a.str("rxlev_min_dbm")?.let { "RXLEV min $it dBm" },
                    a.str("ms_txpwr_max_dbm")?.let { "MS max $it dBm" },
                ).joinToString(" · ")),
            ))
        }
        d.obj("control")?.let { c ->
            row("Kanały", "${c.str("ccch")} · AGCH res ${c.str("agch_res")} · PCH co ${c.str("pa_mfrms")} MF")
            row("Sieć rdzeniowa", listOfNotNull(
                c.str("mscr"),
                if (c.truthy("att")) "IMSI attach" else null,
                c.str("t3212_min")?.takeIf { (c.num("t3212_min") ?: 0.0) != 0.0 }?.let { "LU co $it min" },
                c.str("rlt")?.let { "RLT $it" },
            ).joinToString(" · "))
        }
        d.obj("gprs")?.let { g ->
            row("GPRS", listOfNotNull(
                g.str("rac")?.let { "RAC $it" }, g.str("nmo")?.let { "NMO $it" }, if (g.truthy("egprs")) "EDGE" else null,
            ).joinToString(" · ").ifEmpty { "tak" })
        }
        d.arfcnList("cell_alloc").let { if (it.isNotEmpty()) row("Alokacja (SI1)", "${arfcns(it)} (${it.size} ARFCN)") }
        row("Odbiór", listOfNotNull(
            d.str("level_db")?.let { "poziom $it dB" },
            d.str("cfo_hz")?.let { "CFO $it Hz" + (d.str("cfo_ppm")?.let { p -> " ($p ppm)" } ?: "") },
            d.obj("load")?.let { "paging ${it.str("paging_s")}/s · IA ${it.str("imm_ass_s")}/s" },
        ).joinToString(" · "))
        val (dcs, g900) = d.arfcnList("gsm_neighbours").partition { it in 512..885 }
        rowLines("Sąsiedzi GSM", listOfNotNull(
            if (g900.isNotEmpty()) CellLine("900: ${arfcns(g900)}") else null,
            if (dcs.isNotEmpty()) CellLine("1800: ${arfcns(dcs)}") else null,
        ))
        umtsRow(d)
        rowLines("LTE", d.objects("lte_neighbours").map { n ->
            CellLine(listOfNotNull(
                listOfNotNull(n.str("band")?.let { "B$it" }, n.str("dl_mhz")?.let { "$it MHz" }).joinToString(" ").ifEmpty { null },
                "EARFCN ${n.str("earfcn")}",
                n.str("priority")?.let { "prio $it" },
            ).joinToString(" · "))
        })
        row("SI", d.strings("si").joinToString(" "), LogColor.GRAY)
        row("Uwaga", d.str("note"), LogColor.YELLOW)
    }

    private fun MutableList<CellRow>.umtsRow(d: JsonObject) =
        rowLines("UMTS", d.objects("umts_neighbours").map { n ->
            CellLine("${n.str("dl_mhz") ?: "?"} MHz · UARFCN ${n.str("uarfcn")}" + (n.str("cells")?.let { " · $it kom." } ?: ""))
        })

    private fun MutableList<CellRow>.row(label: String, value: String?, color: LogColor = LogColor.NORMAL) {
        if (!value.isNullOrEmpty()) add(CellRow(label, listOf(CellLine(value, color))))
    }

    private fun MutableList<CellRow>.rowLines(label: String, lines: List<CellLine>) {
        val l = lines.filter { it.text.isNotEmpty() }
        if (l.isNotEmpty()) add(CellRow(label, l))
    }

    companion object {
        private const val MAX_HISTORY = 100

        val OPERATORS = mapOf(
            "260-01" to "Plus", "260-02" to "T-Mobile", "260-03" to "Orange", "260-06" to "Play",
            "260-17" to "Aero2", "260-34" to "NetWorkS!",
        )

        private fun plmn(p: String) = p + (OPERATORS[p]?.let { " $it" } ?: "")

        fun mhz(hz: Long?): String =
            if (hz == null || hz <= 0) "?" else String.format(Locale.US, "%.1f MHz", hz / 1e6)

        /** Zwarte zakresy: "2–12, 14, 15, 41–43". */
        fun arfcns(list: List<Int>): String {
            val out = ArrayList<String>()
            var i = 0
            while (i < list.size) {
                var j = i
                while (j + 1 < list.size && list[j + 1] == list[j] + 1) j++
                if (j - i >= 2) out.add("${list[i]}–${list[j]}") else (i..j).forEach { out.add("${list[it]}") }
                i = j + 1
            }
            return out.joinToString(", ")
        }
    }
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.num(key: String): Double? = str(key)?.toDoubleOrNull()
private fun JsonObject.long(key: String): Long? = num(key)?.toLong()
private fun JsonObject.bool(key: String): Boolean = str(key) == "true"
private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()
private fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
private fun JsonObject.arfcnList(key: String): List<Int> = objects(key).mapNotNull { it.num("arfcn")?.toInt() }

/** Prawdziwość jak w JS (pole bywa liczbą, flagą albo obiektem). */
private fun JsonObject.truthy(key: String): Boolean = when (val v = this[key]) {
    null -> false
    is JsonPrimitive -> v.contentOrNull.let { it != null && it != "" && it != "false" && it.toDoubleOrNull() != 0.0 }
    else -> true
}
