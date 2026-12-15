package pl.sp8mb.owrx.ui.receiver

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Płynne przewijanie poza pasmo SDR. Widok to [start, end] w ułamkach bieżącego pasma
 * (0..1 = całe pasmo, poza tym zakresem = jeszcze nieodbierane częstotliwości).
 */
object BandHop {
    /** O jaką część ekranu można wyjechać za krawędź w oczekiwaniu na nowe pasmo. */
    const val MAX_OVERPAN = 0.6
    private const val DRAG_TRIGGER = 0.2       // w trakcie przeciągania
    private const val RELEASE_TRIGGER = 0.05   // po puszczeniu palca
    private const val LEAD_MARGIN = 0.05

    /** Wyjazd za krawędź w częściach ekranu: < 0 w dół, > 0 w górę, 0 = widok w paśmie. */
    fun overshoot(start: Double, end: Double): Double {
        val span = end - start
        return when {
            end > 1.0 -> (end - 1.0) / span
            start < 0.0 -> start / span
            else -> 0.0
        }
    }

    /**
     * Nowy środek pasma albo null, gdy przeskok niepotrzebny. Widok ląduje przy przeciwnej krawędzi
     * nowego pasma (najwięcej miejsca na dalsze przewijanie), ale zawsze cały w paśmie — więc
     * wszystko, co było na ekranie i w starym paśmie, zostaje.
     */
    fun target(start: Double, end: Double, center: Long, rate: Int, dragging: Boolean): Long? {
        val over = overshoot(start, end)
        if (kotlin.math.abs(over) < if (dragging) DRAG_TRIGGER else RELEASE_TRIGGER) return null
        val margin = min(LEAD_MARGIN, max(0.0, (1.0 - (end - start)) / 2))
        val hop = if (over > 0) start - margin else end - 1.0 + margin
        val c = ((center + hop * rate) / 1000.0).roundToLong() * 1000
        return c.takeIf { it > rate / 2 && it != center }
    }
}
