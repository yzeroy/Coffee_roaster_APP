package cz.prazicka.sim

import cz.prazicka.data.Recorder
import cz.prazicka.data.RoastRecord
import cz.prazicka.protocol.RoasterState
import cz.prazicka.protocol.Status
import cz.prazicka.protocol.bool
import cz.prazicka.protocol.int
import cz.prazicka.protocol.parseObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zapnutí záznamu během pražení nesmí vynulovat graf (průběh i značky se převezmou). */
class RecordMidRoastTest {
    private val sim = PortentaSimulator(seed = 3)
    private val received = ArrayList<JsonObject>()
    private val conn = sim.connect({ parseObject(it)?.let { o -> received.add(o) } }, { })
    private var id = 1
    private val saved = ArrayList<RoastRecord>()
    private val rec = Recorder("test", { saved.add(it) }, { })

    private fun send(t: String, p: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val my = id++
        val before = received.size
        sim.receive(conn, buildJsonObject { put("t", t); put("id", my); p() }.toString())
        return received.drop(before).first { it.int("id") == my }
    }

    private fun second() {
        for (i in 1..10) { sim.step(100, 100); rec.onStatus(Status.parse(sim.statusJson())) }
        send("ping")
    }

    @Test
    fun zaznamPrevezmeDosavadniPrubeh() {
        assertTrue(send("hello") { put("token", "simulace-test"); put("app", "0.2.0-test.1"); put("proto", 1) }.bool("ok") == true)
        var t = 0
        while (t < 60 && Status.parse(sim.statusJson()).state != RoasterState.READY) { second(); t++ }
        rec.nextManualChoice = false
        send("heat_start") { put("sp", 200.0) }
        repeat(60) { second() }
        rec.addLocalMark("charge")
        repeat(30) { second() }
        val liveBefore = rec.live.value
        val heating = RoasterState.entries.filter { it.heating }.map { it.name }
        val heatSpan = liveBefore.last().t - liveBefore.first { it.state in heating }.t
        assertTrue(rec.startNow())
        val r = rec.current.value
        assertNotNull(r); r!!
        val span = r.samples.last().t - r.samples.first().t
        assertTrue("záznam má obsahovat dosavadní ohřev ($span s z $heatSpan s)", span >= heatSpan - 2.0)
        assertNotNull("vsypání se má převzít", r.chargeT)
        repeat(5) { second() }
        val r2 = rec.current.value!!
        assertTrue(r2.samples.size > r.samples.size)
        assertEquals(1, r2.marks.count { it.event == "charge" })
        // čas pokračuje navazujícím způsobem (bez skoku na 0)
        val tail = r2.samples.takeLast(10).map { it.t }
        assertTrue(tail.zipWithNext().all { (a, b) -> b > a && b - a < 2.0 })
        assertTrue(tail.last() >= span)
    }
}
