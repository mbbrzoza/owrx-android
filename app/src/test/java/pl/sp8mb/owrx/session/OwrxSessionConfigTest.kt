package pl.sp8mb.owrx.session

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class OwrxSessionConfigTest {
    private fun session() = OwrxSession(OkHttpClient(), AudioPipeline(null, null))

    private fun OwrxSession.profile(id: String, center: Long, mod: String) = handleMessage(
        """{"type":"config","value":{"sdr_id":"rtl","profile_id":"$id","center_freq":$center,""" +
            """"samp_rate":2400000,"start_mod":"$mod","start_offset_freq":0}}"""
    )

    @Test
    fun `gsm mode is dropped on a profile outside gsm bands`() {
        val s = session()
        s.profile("gsm", 936_000_000, "nfm")
        s.setDsp(mod = "gsm")
        s.profile("gsm2", 938_000_000, "nfm")
        assertEquals("gsm", s.desired.value.mod)      // dalej pasmo GSM
        s.profile("tetra", 425_762_500, "tetra")
        assertEquals("tetra", s.desired.value.mod)
    }

    @Test
    fun `remembered gsm mode does not survive a start on a tetra profile`() {
        val s = session()
        s.restoreDesiredState(DesiredState(mod = "gsm"))
        s.profile("tetra", 425_762_500, "tetra")
        assertEquals("tetra", s.desired.value.mod)
    }

    @Test
    fun `manual choice and ordinary modes are left alone`() {
        val s = session()
        s.profile("tetra", 425_762_500, "tetra")
        s.setDsp(mod = "lte")                         // świadomie: LTE 424 MHz
        s.profile("tetra", 425_762_500, "tetra")
        assertEquals("lte", s.desired.value.mod)
        s.setDsp(mod = "nfm")
        s.profile("inny", 145_000_000, "usb")
        assertEquals("nfm", s.desired.value.mod)
    }

    @Test
    fun `station keeps its frequency when the centre moves`() {
        val s = session()
        s.profile("tetra", 425_762_500, "tetra")
        s.setDsp(offsetFreq = -500_000)
        s.handleMessage("""{"type":"config","value":{"center_freq":426250000,"start_offset_freq":-487500}}""")
        assertEquals(-987_500, s.desired.value.offsetFreq)
        assertEquals(425_762_500L to 2_400_000, s.profileRanges.value.values.single())
    }
}
