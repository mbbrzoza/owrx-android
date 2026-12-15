package pl.sp8mb.owrx.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.sp8mb.owrx.ui.receiver.BandHop

class BandHopTest {
    private val c = 425_762_500L
    private val r = 2_400_000

    /** Widok po przeskoku, w ułamkach nowego pasma. */
    private fun after(s: Double, e: Double, target: Long) = ((target - c).toDouble() / r).let { s - it to e - it }

    @Test
    fun `full view lands exactly on the new band`() {
        val t = BandHop.target(0.25, 1.25, c, r, dragging = true)!!
        val (s, e) = after(0.25, 1.25, t)
        assertEquals(0.0, s, 0.001)
        assertEquals(1.0, e, 0.001)
    }

    @Test
    fun `zoomed view keeps everything on screen with room ahead`() {
        for ((s0, e0) in listOf(0.85 to 1.05, -0.05 to 0.15)) {
            val t = BandHop.target(s0, e0, c, r, dragging = true)!!
            val (s, e) = after(s0, e0, t)
            assertTrue("$s..$e", s >= 0.0 && e <= 1.0)
            assertTrue((t > c) == (s0 > 0))
            assertEquals(0.75, if (t > c) 1 - e else s, 0.01)   // wolne miejsce przed nami
        }
    }

    @Test
    fun `no hop inside the band or on a small overshoot`() {
        assertNull(BandHop.target(0.0, 1.0, c, r, dragging = false))
        assertNull(BandHop.target(0.1, 1.1, c, r, dragging = true))
        assertNull(BandHop.target(0.03, 1.03, c, r, dragging = false))
        assertNull(BandHop.target(-0.5, 0.5, 1_200_000, r, dragging = true))   // poniżej 0 Hz
    }
}
