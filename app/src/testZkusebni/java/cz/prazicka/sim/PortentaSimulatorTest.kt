package cz.prazicka.sim

import cz.prazicka.data.Recipe
import cz.prazicka.protocol.RoasterState
import cz.prazicka.protocol.Status
import cz.prazicka.protocol.bool
import cz.prazicka.protocol.int
import cz.prazicka.protocol.parseObject
import cz.prazicka.protocol.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortentaSimulatorTest {

    private class Harness {
        val sim = PortentaSimulator(seed = 1)
        val received = ArrayList<JsonObject>()
        var closed = false
        val connId = sim.connect({ line -> parseObject(line)?.let { received.add(it) } }, { closed = true })
        private var nextId = 1

        fun send(t: String, params: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): JsonObject {
            val id = nextId++
            val before = received.size
            sim.receive(connId, buildJsonObject { put("t", t); put("id", id); params() }.toString())
            return received.drop(before).first { (it.str("t") == "ack" || it.str("t") == "hello_ack") && it.int("id") == id }
        }

        fun hello(token: String = "simulace-test") = send("hello") {
            put("token", token); put("app", "0.1.0-test.1"); put("proto", 1); put("variant", "test")
        }

        /** Krok po 100 ms, s pingem každou sekundu (jinak by nastal výpadek spojení). */
        fun run(seconds: Double, ping: Boolean = true) {
            val steps = (seconds * 10).toInt()
            for (i in 1..steps) {
                sim.step(100, 100)
                if (ping && i % 10 == 0) send("ping")
            }
        }

        fun status(): Status = Status.parse(sim.statusJson())

        fun runUntil(maxSeconds: Double, cond: (Status) -> Boolean): Boolean {
            var t = 0.0
            while (t < maxSeconds) {
                run(1.0)
                t += 1.0
                if (cond(status())) return true
            }
            return false
        }

        fun events(code: String) = received.filter { it.str("t") == "event" && it.str("code") == code }
    }

    private fun booted(): Harness {
        val h = Harness()
        assertTrue(h.hello().bool("ok") == true)
        assertTrue("simulátor se má dostat do READY", h.runUntil(40.0) { it.state == RoasterState.READY })
        return h
    }

    @Test
    fun spatnyTokenOdmitnut() {
        val h = Harness()
        val ack = h.hello("spatny-token")
        assertFalse(ack.bool("ok") == true)
        assertEquals("bad_token", ack.str("err"))
        assertTrue(h.closed)
    }

    @Test
    fun prikazPredPrihlasenimOdmitnut() {
        val h = Harness()
        assertEquals("not_auth", h.send("ping").str("err"))
    }

    @Test
    fun startDoReady() {
        val h = booted()
        val s = h.status()
        assertEquals(0, s.fault.code)
        assertTrue(s.vfd.all { (it.hz ?: 0.0) <= 1.0 })
    }

    @Test
    fun ohrevZapaliAPrejdeDoRunning() {
        val h = booted()
        assertTrue(h.send("heat_start").bool("ok") == true)
        assertTrue(h.runUntil(40.0) { it.state == RoasterState.RUNNING })
        val s = h.status()
        assertEquals(1, s.burner.flame)
        assertEquals("manual", s.ctrl.mode)
        assertTrue((s.vfd[0].cmd ?: 0.0) >= 10.0)
    }

    @Test
    fun ohrevSCilovouTeplotouPrejdeDoPid() {
        val h = booted()
        assertTrue(h.send("heat_start") { put("sp", 205.0) }.bool("ok") == true)
        assertTrue(h.runUntil(40.0) { it.state == RoasterState.RUNNING })
        h.run(1.0)
        val s = h.status()
        assertEquals("pid", s.ctrl.mode)
        assertEquals(205.0, s.ctrl.sp ?: 0.0, 0.01)
        assertEquals("out_of_range", h.send("heat_stop").let { h.send("heat_start") { put("sp", 300) } }.str("err"))
    }

    @Test
    fun ackPredUdalosti() {
        val h = booted()
        val before = h.received.size
        h.send("heat_start")
        val after = h.received.drop(before)
        val ackIdx = after.indexOfFirst { it.str("t") == "ack" }
        val evIdx = after.indexOfFirst { it.str("t") == "event" }
        assertTrue(ackIdx >= 0 && evIdx > ackIdx)
    }

    @Test
    fun zaOhrevuNejdeZastavitBuben() {
        val h = booted()
        h.send("heat_start")
        h.runUntil(40.0) { it.state == RoasterState.RUNNING }
        val ack = h.send("vfd_set") { put("vfd", 0); put("pct", 0) }
        assertTrue(ack.bool("ok") == true)
        assertTrue((h.status().vfd[0].cmd ?: 0.0) > 0.0)
    }

    @Test
    fun vypadekSpojeniZaOhrevuZpusobiPaniku() {
        val h = booted()
        h.send("heat_start")
        assertTrue(h.runUntil(40.0) { it.state == RoasterState.RUNNING })
        h.run(16.0, ping = false)
        val s = h.status()
        assertEquals(RoasterState.HALTED, s.state)
        assertEquals(7, s.fault.code)
        assertEquals(100.0, s.vfd[0].cmd ?: 0.0, 0.01)
    }

    @Test
    fun plamenNenaskociAChyba12() {
        val h = booted()
        h.send("sim_flame") { put("fails", true) }
        h.send("heat_start")
        assertTrue(h.runUntil(60.0) { it.state == RoasterState.HALTED })
        assertEquals(12, h.status().fault.code)
    }

    @Test
    fun restartZChybyAZablokovanyOhrev() {
        val h = booted()
        h.send("sim_di") { put("stop", false) }
        h.run(1.0)
        assertEquals(1, h.status().fault.code)
        assertEquals("bad_state", h.send("restart").str("err"))
        h.send("sim_di") { put("stop", true) }
        assertTrue(h.send("restart").bool("ok") == true)
        assertTrue(h.runUntil(60.0) { it.state == RoasterState.READY })
        assertTrue(h.status().heatBlocked)
        assertEquals("bad_state", h.send("heat_start").str("err"))
        h.send("heat_stop")
        assertFalse(h.status().heatBlocked)
    }

    @Test
    fun spatnaRecepturaOdmitnuta() {
        val h = booted()
        val bad = Recipe.sample().copy(curve = emptyList())
        val ack = h.send("recipe_load") { put("recipe", bad.toApiJson()) }
        assertEquals("bad_recipe", ack.str("err"))
    }

    @Test
    fun prubehReceptury() {
        val h = booted()
        assertTrue(h.send("recipe_load") { put("recipe", Recipe.sample().toApiJson()) }.bool("ok") == true)
        assertTrue(h.send("recipe_start").bool("ok") == true)
        assertTrue("předehřev má skončit výzvou ke vsypání", h.runUntil(1200.0) { it.roast?.chargeReady == true })
        assertEquals("recipe", h.status().ctrl.mode)
        assertTrue(h.send("roast_event") { put("event", "charge") }.bool("ok") == true)
        assertEquals("roast", h.status().roast?.phase)
        h.run(100.0)
        assertTrue(h.send("roast_event") { put("event", "fc_start") }.bool("ok") == true)
        assertTrue(h.send("roast_event") { put("event", "drop") }.bool("ok") == true)
        // API 1.16: vysypání recepturu ukončí, chlazení není součástí receptury
        val s = h.status()
        assertEquals("loaded", s.roast?.phase)
        assertEquals(RoasterState.READY, s.state)
        assertTrue(h.events("roast").any { it.str("roast_event") == "end" })
        h.run(1.0)
        assertEquals("chlazení se samo nezapne", 0.0, h.status().vfd[3].cmd ?: -1.0, 0.01)
        assertEquals("buben běží dál", true, (h.status().vfd[0].cmd ?: 0.0) > 0.0)
        // recipe_end ve fázi loaded je ok bez účinku
        assertTrue(h.send("recipe_end").bool("ok") == true)
        assertEquals("loaded", h.status().roast?.phase)
        assertTrue(h.events("roast").any { it.str("roast_event") == "fc_start" })
    }

    @Test
    fun eventLogVraciZmeskane() {
        val h = booted()
        val before = h.received.size
        val ack = h.send("event_log") { put("since", 0) }
        assertTrue((ack.int("count") ?: 0) > 3)
        val replays = h.received.drop(before).filter { it.bool("replay") == true }
        assertEquals(ack.int("count"), replays.size)
    }

    @Test
    fun noveSpojeniNahradiStare() {
        val h = booted()
        var oldClosed = false
        val second = ArrayList<JsonObject>()
        val id2 = h.sim.connect({ parseObject(it)?.let { o -> second.add(o) } }, { })
        h.sim.receive(id2, """{"t":"hello","id":1,"token":"simulace-test","app":"x","proto":1}""")
        assertNotNull(second.firstOrNull { it.str("t") == "hello_ack" && it.bool("ok") == true })
        assertTrue(h.received.any { it.str("t") == "bye" && it.str("reason") == "replaced" })
        oldClosed = h.closed
        assertTrue(oldClosed)
    }

    @Test
    fun teplotaOkoliAKominu() {
        val h = booted()
        assertTrue(h.send("heat_start") { put("sp", 200.0) }.bool("ok") == true)
        var maxDiff = 0.0
        var airMin = 99.0
        var airMax = 0.0
        for (i in 1..900) {
            h.run(1.0)
            val t = h.status().temps
            val bt = t.bt ?: continue
            val exh = t.exh ?: continue
            val air = t.air ?: continue
            maxDiff = maxOf(maxDiff, kotlin.math.abs(exh - bt))
            airMin = minOf(airMin, air); airMax = maxOf(airMax, air)
        }
        assertTrue("odtah se liší od zrna o $maxDiff", maxDiff <= 10.0)
        assertTrue("okolí $airMin–$airMax", airMin >= 22.0 && airMax <= 28.0)
        assertTrue("zrno má dosáhnout cíle", kotlin.math.abs((h.status().temps.bt ?: 0.0) - 200.0) < 5.0)
    }

    @Test
    fun predehrevSVydrzi() {
        val h = booted()
        val r = Recipe.sample().copy(preheatS = 120)
        assertTrue(h.send("recipe_load") { put("recipe", r.toApiJson()) }.bool("ok") == true)
        assertTrue(h.send("recipe_start").bool("ok") == true)
        assertTrue("teplota předehřevu má být dosažena", h.runUntil(1200.0) { it.roast?.preheatLeftS != null })
        assertTrue(h.events("roast").any { it.str("roast_event") == "preheat_hold" })
        assertFalse(h.status().roast!!.chargeReady)
        h.run(60.0)
        val left = h.status().roast!!.preheatLeftS!!
        assertTrue("zbývá $left", left in 50.0..65.0)
        assertFalse(h.status().roast!!.chargeReady)
        assertTrue(h.runUntil(120.0) { it.roast?.chargeReady == true })
    }

    @Test
    fun ladeniZKliduSProhratim() {
        val h = booted()
        val ack = h.send("autotune_start") {
            put("sp", 180.0); put("gas_low", 20.0); put("gas_high", 60.0); put("cycles", 2)
            put("soak_sp", 190.0); put("soak_s", 120)
        }
        assertTrue(ack.toString(), ack.bool("ok") == true)
        assertEquals("ignite", h.status().ctrl.autotune?.phase)
        assertFalse(h.send("heat_start").bool("ok") == true)
        assertTrue("má přejít do prohřátí", h.runUntil(120.0) { it.ctrl.autotune?.phase == "soak" })
        assertEquals(190.0, h.status().ctrl.sp ?: 0.0, 0.01)
        assertEquals("busy", h.send("gas_set") { put("pct", 50.0) }.str("err"))
        assertTrue("prohřátí má odpočítávat", h.runUntil(900.0) { (it.ctrl.autotune?.phaseLeftS ?: 999.0) < 100.0 })
        assertTrue("má najet na cíl", h.runUntil(400.0) { it.ctrl.autotune?.phase == "approach" })
        assertTrue("mají začít kmity", h.runUntil(700.0) { it.ctrl.autotune?.phase == "oscillate" })
        var done = false
        for (i in 1..2400) {
            h.run(1.0)
            if (h.received.any { it.str("t") == "autotune_result" }) { done = true; break }
        }
        assertTrue("ladění má skončit", done)
        val res = h.received.last { it.str("t") == "autotune_result" }
        assertTrue(res.toString(), res.bool("ok") == true)
        assertEquals(RoasterState.RUNNING, h.status().state)
        assertEquals("manual", h.status().ctrl.mode)
    }

    @Test
    fun opakovaneZapaleniDrziPlamen() {
        val h = booted()
        assertTrue(h.send("heat_start") { put("sp", 180.0) }.bool("ok") == true)
        assertTrue(h.runUntil(60.0) { it.state == RoasterState.RUNNING && it.burner.flame == 1 })
        h.run(120.0)
        assertTrue(h.send("reignite").bool("ok") == true)
        var sawPulse = false
        for (i in 1..40) {
            h.run(1.0)
            val st = h.status()
            assertEquals("plamen má zůstat 1", 1, st.burner.flame)
            if (st.burner.ignition) sawPulse = true
        }
        assertTrue(sawPulse)
        assertEquals(RoasterState.RUNNING, h.status().state)
        assertFalse(h.status().burner.ignition)
        assertTrue(h.events("ignition").any { it.str("msg")?.contains("uspesne") == true })
    }

    @Test
    fun opakovaneZapaleniBezPlamene() {
        val h = booted()
        assertTrue(h.send("heat_start").bool("ok") == true)
        assertTrue(h.runUntil(60.0) { it.state == RoasterState.RUNNING })
        h.send("sim_flame") { put("fails", true) }
        assertTrue(h.send("reignite").bool("ok") == true)
        assertTrue(h.runUntil(120.0) { it.state == RoasterState.HALTED })
        assertEquals(12, h.status().fault.code)
    }

    private fun running(): Harness {
        val h = booted()
        h.send("heat_start")
        assertTrue(h.runUntil(40.0) { it.state == RoasterState.RUNNING })
        return h
    }

    @Test
    fun plynNaNulu() {
        val h = running()
        assertEquals("out_of_range", h.send("gas_set") { put("pct", 5) }.str("err"))
        assertTrue(h.send("gas_set") { put("pct", 0) }.bool("ok") == true)
        h.run(2.0)
        var s = h.status()
        assertEquals(RoasterState.RUNNING, s.state)
        assertFalse(s.burner.power)
        assertEquals("manual", s.ctrl.mode)
        // znovu zapálit posunutím plynu
        assertTrue(h.send("gas_set") { put("pct", 40) }.bool("ok") == true)
        assertTrue(h.runUntil(40.0) { it.burner.flame == 1 && it.burner.power })
        h.run(1.0)
        s = h.status()
        assertEquals(RoasterState.RUNNING, s.state)
        assertEquals(40.0, s.burner.gas ?: 0.0, 0.1)
    }

    @Test
    fun poVypnutiPlynuPidZnovuZapali() {
        val h = running()
        h.send("gas_set") { put("pct", 0) }
        h.run(1.0)
        assertTrue(h.send("mode_set") { put("mode", "pid") }.bool("ok") == true)
        assertTrue(h.runUntil(40.0) { it.burner.flame == 1 && it.ctrl.mode == "pid" })
    }

    @Test
    fun zaseknutyBuben() {
        val h = running()
        h.send("sim_vfd") { put("vfd", 0); put("fault", "jam") }
        assertTrue(h.runUntil(30.0) { it.state == RoasterState.HALTED })
        h.run(1.0)
        val s = h.status()
        assertEquals(15, s.fault.code)
        assertEquals(0, s.fault.vfd)
        assertFalse(s.burner.power)
        assertEquals(0.0, s.vfd[0].cmd ?: -1.0, 0.0)
        assertEquals(20.0, s.vfd[1].cmd ?: -1.0, 0.0)
        assertEquals(0.0, s.vfd[2].cmd ?: -1.0, 0.0)
        assertEquals(100.0, s.vfd[3].cmd ?: -1.0, 0.0)

    }

    @Test
    fun spusteniMichaceZapneChlazeni() {
        val h = booted()
        val ack = h.send("vfd_set") { put("vfd", 2); put("pct", 50) }
        assertEquals(100, ack.int("coolfan"))
        h.run(0.5)
        assertEquals(100.0, h.status().vfd[3].cmd ?: 0.0, 0.0)
        // vypnutí chlazení míchač nezastaví – běží dál sám
        h.send("vfd_set") { put("vfd", 3); put("pct", 0) }
        h.run(0.5)
        assertEquals(50.0, h.status().vfd[2].cmd ?: -1.0, 0.0)
        assertEquals(0.0, h.status().vfd[3].cmd ?: -1.0, 0.0)
        // změna rychlosti běžícího míchače chlazení nezapne
        val ack2 = h.send("vfd_set") { put("vfd", 2); put("pct", 70) }
        assertEquals(null, ack2.int("coolfan"))
        h.run(0.5)
        assertEquals(0.0, h.status().vfd[3].cmd ?: -1.0, 0.0)
        // chlazení jde spustit samo
        h.send("vfd_set") { put("vfd", 2); put("pct", 0) }
        h.send("vfd_set") { put("vfd", 3); put("pct", 60) }
        h.run(0.5)
        assertEquals(0.0, h.status().vfd[2].cmd ?: -1.0, 0.0)
        assertEquals(60.0, h.status().vfd[3].cmd ?: -1.0, 0.0)
    }

    @Test
    fun gasSetVPidPrepneNaRucniPresne() {
        val h = booted()
        h.send("heat_start") { put("sp", 200.0) }
        assertTrue(h.runUntil(40.0) { it.state == RoasterState.RUNNING && it.ctrl.mode == "pid" })
        h.run(5.0)
        assertTrue(h.send("gas_set") { put("pct", 45) }.bool("ok") == true)
        h.run(3.0)
        val s = h.status()
        assertEquals("manual", s.ctrl.mode)
        assertEquals(45.0, s.burner.gas ?: 0.0, 0.01)
    }

    @Test
    fun chybaMenicBubnuJeKod15() {
        val h = running()
        h.send("sim_vfd") { put("vfd", 0); put("fault", "err"); put("code", 7) }
        assertTrue(h.runUntil(5.0) { it.state == RoasterState.HALTED })
        assertEquals(15, h.status().fault.code)
    }

    @Test
    fun priVypnutemPlynuReigniteNejde() {
        val h = running()
        h.send("gas_set") { put("pct", 0) }
        h.run(1.0)
        assertEquals("bad_state", h.send("reignite").str("err"))
        // znovu 0 = beze změny
        assertTrue(h.send("gas_set") { put("pct", 0) }.bool("ok") == true)
        // zapalování po vypnutí plynu jde přerušit nulou
        h.send("gas_set") { put("pct", 50) }
        h.run(0.5)
        assertTrue(h.send("gas_set") { put("pct", 0) }.bool("ok") == true)
        h.run(20.0)
        val s = h.status()
        assertEquals(RoasterState.RUNNING, s.state)
        assertFalse(s.burner.power)
    }

    @Test
    fun bangBangDrziCilMeziOffAOn() {
        val h = booted()
        val ack = h.send("ctrl_cfg_set") { put("algo", "onoff"); put("onoff_gas", 80); put("off_gas", 10); put("hyst", 3); put("save", true) }
        assertTrue(ack.bool("ok") == true)
        assertEquals("busy", h.send("ctrl_cfg_set") { put("hyst", 4); put("save", true) }.str("err"))
        assertEquals("out_of_range", h.send("ctrl_cfg_set") { put("off_gas", 90) }.str("err"))
        h.send("heat_start") { put("sp", 180.0) }
        assertTrue(h.runUntil(60.0) { it.state == RoasterState.RUNNING && it.ctrl.mode == "pid" })
        assertEquals("onoff", h.status().ctrl.algo)
        // pod cílem zapnuto
        h.run(3.0)
        assertEquals(80.0, h.status().burner.gas ?: 0.0, 0.01)
        assertTrue("má dosáhnout cíle", h.runUntil(1500.0) { (it.temps.bt ?: 0.0) >= 180.0 })
        h.run(2.0)
        val gases = HashSet<Double>()
        repeat(600) { h.run(1.0); gases += h.status().burner.gas ?: -1.0 }
        assertEquals("plyn jen zapnuto / vypnuto", setOf(10.0, 80.0), gases)
        assertTrue(h.status().burner.power)
    }

    @Test
    fun mekkyStropStahnePlynAVrati() {
        val h = booted()
        assertEquals("missing", h.send("ceiling_set").str("err"))
        assertTrue(h.send("ceiling_set") { put("bt", 120.0) }.bool("ok") == true)
        h.send("heat_start")
        assertTrue(h.runUntil(60.0) { it.state == RoasterState.RUNNING })
        h.send("gas_set") { put("pct", 100) }
        assertTrue("strop se má dosáhnout", h.runUntil(900.0) { it.ctrl.ceilingHold })
        assertEquals(10.0, h.status().burner.gas ?: 0.0, 0.01)
        assertEquals(120.0, h.status().ctrl.ceiling ?: 0.0, 0.01)
        assertTrue(h.events("ceiling").isNotEmpty())
        // během stažení se ruční plyn jen uloží
        h.send("gas_set") { put("pct", 60) }
        h.run(1.0)
        assertEquals(10.0, h.status().burner.gas ?: 0.0, 0.01)
        // zrušení stropu vrátí ruční plyn
        h.send("ceiling_set") { put("bt", JsonNull) }
        h.run(1.0)
        assertFalse(h.status().ctrl.ceilingHold)
        assertEquals(60.0, h.status().burner.gas ?: 0.0, 0.01)
        assertEquals(null, h.status().ctrl.ceiling)
    }

    @Test
    fun stropSeUvolniPodHysterezi() {
        val h = booted()
        h.send("ctrl_cfg_set") { put("hyst", 2) }
        h.send("ceiling_set") { put("bt", 110.0) }
        h.send("heat_start")
        assertTrue(h.runUntil(60.0) { it.state == RoasterState.RUNNING })
        h.send("gas_set") { put("pct", 90) }
        assertTrue(h.runUntil(900.0) { it.ctrl.ceilingHold })
        // zvýšit strop nad aktuální teplotu + hysterezi → uvolnění
        val bt = h.status().temps.bt ?: 110.0
        h.send("ceiling_set") { put("bt", bt + 10) }
        h.run(1.0)
        assertFalse(h.status().ctrl.ceilingHold)
        assertEquals(90.0, h.status().burner.gas ?: 0.0, 0.01)
    }
}
