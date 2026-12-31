package cz.prazicka.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoastAnalysisTest {
    private fun s(t: Double, bt: Double?, exh: Double? = null) =
        Sample(t, bt, null, exh, null, null, null, emptyList(), "RUNNING")

    @Test
    fun rorPrimky() {
        // 6 °C za 60 s → 6 °C/min, odtah 12 °C/min
        val samples = (0..120).map { s(it.toDouble(), 100.0 + it * 0.1, 200.0 + it * 0.2) }
        val bt = RoastAnalysis.ror(samples, { it.bt })
        val exh = RoastAnalysis.ror(samples, { it.exh })
        assertEquals(6.0, bt.last().second, 0.01)
        assertEquals(12.0, exh.last().second, 0.01)
        assertTrue(bt.first().first >= 15.0)
    }

    @Test
    fun rorPreskociNull() {
        val samples = (0..60).map { s(it.toDouble(), if (it % 5 == 0) null else 100.0 + it * 0.1) }
        assertEquals(6.0, RoastAnalysis.ror(samples, { it.bt }).last().second, 0.01)
    }

    @Test
    fun predpoved() {
        val samples = (0..120).map { s(it.toDouble(), 100.0 + it * 0.1).copy(ror = 6.0) }
        val p = RoastAnalysis.predict(samples, 60.0)
        assertNotNull(p); p!!
        assertEquals(120.0, p.first.first, 0.01)
        assertEquals(180.0, p.second.first, 0.01)
        assertEquals(118.0, p.second.second, 0.05)
    }

    @Test
    fun stopkyNebeziPriPredehrevu() {
        val c = RoastAnalysis.clock(listOf(Mark("preheat", 0.0, null), Mark("preheat_hold", 300.0, null)), 600.0)
        assertNull(c.total); assertNull(c.lap)
    }

    @Test
    fun stopkyOdVsypaniANulujeKazdaUdalost() {
        val m = mutableListOf(Mark("preheat", 0.0, null), Mark("charge", 10.0, null))
        var c = RoastAnalysis.clock(m, 100.0)
        assertEquals(90.0, c.total!!, 0.0); assertEquals(90.0, c.lap!!, 0.0); assertEquals("charge", c.lapFrom)
        m += Mark("tp", 100.0, null)
        c = RoastAnalysis.clock(m, 130.0)
        assertEquals(30.0, c.lap!!, 0.0); assertEquals("tp", c.lapFrom)
        m += Mark("note", 140.0, null, "poznámka") // poznámka stopky nenuluje
        m += Mark("maillard", 200.0, null)
        c = RoastAnalysis.clock(m, 210.0)
        assertEquals(10.0, c.lap!!, 0.0); assertEquals("maillard", c.lapFrom)
        m += Mark("maillard_end", 300.0, null)
        m += Mark("fc_start", 400.0, null)
        c = RoastAnalysis.clock(m, 430.0)
        assertEquals(30.0, c.lap!!, 0.0); assertEquals("fc_start", c.lapFrom)
        m += Mark("drop", 500.0, null)
        c = RoastAnalysis.clock(m, 600.0)
        assertEquals(490.0, c.total!!, 0.0) // zastaví se při vysypání
        assertEquals(100.0, c.lap!!, 0.0)
        assertEquals("fc_start", c.lapFrom)
    }

    @Test
    fun useky() {
        val m = listOf(
            Mark("preheat", 0.0, null), Mark("charge", 10.0, null), Mark("tp", 100.0, null),
            Mark("note", 120.0, null), Mark("maillard", 250.0, null), Mark("fc_start", 400.0, null), Mark("drop", 520.0, null),
        )
        val seg = RoastAnalysis.segments(m)
        assertEquals(listOf("charge", "tp", "maillard", "fc_start"), seg.map { it.from.event })
        assertEquals(listOf(90.0, 150.0, 150.0, 120.0), seg.map { it.duration })
        assertTrue(RoastAnalysis.segments(listOf(Mark("preheat", 0.0, null))).isEmpty())
    }

    @Test
    fun posunutaZnackaMeniPoradi() {
        // značky nemusí být seřazené (po posunu) – úseky jdou podle času
        val m = listOf(Mark("charge", 0.0, null), Mark("maillard", 200.0, null), Mark("tp", 90.0, null))
        assertEquals(listOf("charge", "tp"), RoastAnalysis.segments(m).map { it.from.event })
    }

    @Test
    fun vyvojDtr() {
        val m = mutableListOf(Mark("charge", 0.0, null))
        assertNull(RoastAnalysis.dtr(m, 300.0))
        m += Mark("fc_start", 480.0, null)
        // během pražení do aktuálního času: (540-480)/540
        assertEquals(60.0 / 540.0 * 100.0, RoastAnalysis.dtr(m, 540.0)!!.pct, 0.001)
        m += Mark("drop", 600.0, null)
        val d = RoastAnalysis.dtr(m, 900.0)!!
        assertEquals(20.0, d.pct, 0.001) // příklad z Artisanu: crack 8:00, vysypání 10:00
        assertEquals(120.0, d.devS, 0.001)
    }

    @Test
    fun popiskyMimoPlochuSeNekresli() {
        assertNull(RoastAnalysis.labelAt(1200f, 10f, 1000f, 500f))
        assertNull(RoastAnalysis.labelAt(10f, 600f, 1000f, 500f))
        assertNull(RoastAnalysis.labelAt(995f, 10f, 1000f, 500f))
        assertNull(RoastAnalysis.labelAt(Float.NaN, 10f, 1000f, 500f))
        assertEquals(0f to 20f, RoastAnalysis.labelAt(-300f, 20f, 1000f, 500f))
        assertEquals(100f to 20f, RoastAnalysis.labelAt(100f, 20f, 1000f, 500f))
    }
}
