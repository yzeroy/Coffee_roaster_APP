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
        // na začátku není plné okno
        assertTrue(bt.first().first >= 15.0)
    }

    @Test
    fun rorPreskociNull() {
        val samples = (0..60).map { s(it.toDouble(), if (it % 5 == 0) null else 100.0 + it * 0.1) }
        val r = RoastAnalysis.ror(samples, { it.bt })
        assertEquals(6.0, r.last().second, 0.01)
    }

    @Test
    fun predpoved() {
        val samples = (0..120).map { s(it.toDouble(), 100.0 + it * 0.1).copy(ror = 6.0) }
        val p = RoastAnalysis.predict(samples, 60.0)
        assertNotNull(p); p!!
        assertEquals(120.0, p.first.first, 0.01)
        assertEquals(180.0, p.second.first, 0.01)
        assertEquals(112.0 + 6.0, p.second.second, 0.05)
    }

    /** Průběh: vsypání v 0 s na 200 °C, pád na 90 °C v 90 s, pak 0,5 °C/s nahoru. */
    private fun roast(until: Int): List<Sample> = (0..until).map { i ->
        val t = i.toDouble()
        val bt = if (t <= 90) 200.0 - (110.0 * t / 90.0) else 90.0 + (t - 90) * 0.5
        s(t, bt)
    }

    @Test
    fun automatickeZnacky() {
        val marks = listOf(Mark("charge", 0.0, 200.0))
        val res = RoastAnalysis.autoMarks(roast(300), marks, 145.0, 165.0)
        val tp = res.first { it.event == "tp" }
        assertEquals(90.0, tp.t, 1.0)
        val m = res.first { it.event == "maillard" }
        assertEquals(200.0, m.t, 1.0) // 90 + (145-90)/0,5
        val me = res.first { it.event == "maillard_end" }
        assertEquals(240.0, me.t, 1.0)
        // znovu se nepřidají
        assertTrue(RoastAnalysis.autoMarks(roast(300), marks + res, 145.0, 165.0).isEmpty())
        // po vysypání se nic nepřidává
        assertTrue(RoastAnalysis.autoMarks(roast(300), marks + Mark("drop", 250.0, 170.0), 145.0, 165.0).isEmpty())
    }

    @Test
    fun konecMaillardaNejpozdejiPrvniCrack() {
        val marks = listOf(Mark("charge", 0.0, 200.0), Mark("fc_start", 220.0, 155.0))
        val res = RoastAnalysis.autoMarks(roast(300), marks, 145.0, 165.0)
        assertEquals(220.0, res.first { it.event == "maillard_end" }.t, 1.0)
    }

    @Test
    fun obratAzKdyzTeplotaStoupne() {
        val marks = listOf(Mark("charge", 0.0, 200.0))
        // v 91 s teplota teprve začala stoupat (o 0,5 °C) – obrat ještě není jistý
        val res = RoastAnalysis.autoMarks(roast(91), marks, 145.0, 165.0)
        assertTrue(res.none { it.event == "tp" })
    }

    @Test
    fun stopky() {
        assertNull(RoastAnalysis.clock(emptyList(), 10.0).total)
        val m = mutableListOf(Mark("charge", 10.0, null))
        var c = RoastAnalysis.clock(m, 100.0)
        assertEquals(90.0, c.total!!, 0.0); assertNull(c.lap)
        m += Mark("fc_start", 400.0, null)
        c = RoastAnalysis.clock(m, 430.0)
        assertEquals(30.0, c.lap!!, 0.0); assertEquals("fc_start", c.lapFrom)
        m += Mark("fc_end", 450.0, null)
        c = RoastAnalysis.clock(m, 460.0)
        assertEquals(10.0, c.lap!!, 0.0); assertEquals("fc_end", c.lapFrom)
        m += Mark("drop", 500.0, null)
        c = RoastAnalysis.clock(m, 600.0)
        assertEquals(490.0, c.total!!, 0.0) // zastaví se při vysypání
        assertEquals(50.0, c.lap!!, 0.0)
    }
}
