package cz.prazicka

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.prazicka.data.AppSettings
import cz.prazicka.data.Recipe
import cz.prazicka.data.RecipeFromRecord
import cz.prazicka.data.RecipeValidator
import cz.prazicka.data.ReleaseInfo
import cz.prazicka.data.RoastRecord
import cz.prazicka.data.SettingsStore
import cz.prazicka.data.Updater
import cz.prazicka.net.Discovery
import cz.prazicka.net.DiscoveryResult
import cz.prazicka.net.PortentaClient
import cz.prazicka.data.RoastAnalysis
import cz.prazicka.protocol.RoasterState
import cz.prazicka.protocol.Texts
import cz.prazicka.protocol.fmt0
import cz.prazicka.protocol.r1
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

data class UpdateUi(
    val checking: Boolean = false,
    val latest: ReleaseInfo? = null,
    val upToDate: Boolean = false,
    val error: String? = null,
    val progress: Float? = null,
    val file: File? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val c: AppContainer = (app as PrazickaApp).container
    val client: PortentaClient = c.client

    val status = client.status
    val link = client.link
    val eventLog = client.eventLog
    val traffic = client.traffic
    val pid = client.pid
    /** Konfigurace řízení uložená v Portentě (bang-bang, API 8.4a). */
    val ctrlCfg = client.ctrlCfg
    val diag = client.diag
    val portentaRecipe = client.portentaRecipe
    val autotuneResult = client.autotuneResult
    val settings: StateFlow<AppSettings> = c.settings.settings
    val recipes = c.recipes.recipes
    val records = c.records.records
    val currentRecord = c.recorder.current
    val live = c.recorder.live
    val liveMarks = c.recorder.liveMarks
    val manualCooling = c.recorder.manualCooling
    val manualPreheat = c.preheat.ui
    val selftest = c.selftest.ui

    val heating: StateFlow<Boolean> = status.map { it?.state?.heating == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()
    fun toast(m: String) { _messages.tryEmit(m) }

    private val _update = MutableStateFlow(UpdateUi())
    val update: StateFlow<UpdateUi> = _update.asStateFlow()

    /** Recepturu, kterou má editor otevřít (např. po vytvoření ze záznamu). */
    val openRecipeId = MutableStateFlow<String?>(null)

    init {
        val s = settings.value
        if (s.checkUpdatesOnStart && System.currentTimeMillis() - s.lastUpdateCheck > 6 * 3600_000L) {
            checkUpdate(silent = true)
        }
    }

    // ------------------------------------------------------------ příkazy

    fun cmd(t: String, okMsg: String? = null, params: JsonObjectBuilder.() -> Unit = {}): Job = viewModelScope.launch {
        val r = client.command(t, params)
        if (!r.ok) toast(Texts.err(r.err, r.msg)) else if (okMsg != null) toast(okMsg)
    }

    private var gasJob: Job? = null
    private var pendingGas = 0.0
    private var lastGasSent = 0L

    /** Firmware umí vypnout plyn během pražení (API 15.2, cap `gas_off`). */
    val canGasOff: Boolean get() = client.hello?.has("gas_off") == true
    /** Firmware umí bang-bang a měkký strop (API 8.4a). */
    val canOnOff: Boolean get() = client.hello?.has("onoff") == true
    val canCeiling: Boolean get() = client.hello?.has("ceiling") == true
    /** Firmware umí PID (předehřev automatem). */
    val hasPid: Boolean get() = client.hello?.has("pid") == true

    /**
     * Plyn z posuvníku: nejvýš 2× za sekundu a vždy poslední hodnota (API 3.2).
     * Pod 5 % = vypnout plyn (jen s `gas_off`), jinak 10–100 %.
     */
    fun setGas(pct: Double) {
        pendingGas = when {
            pct < 5.0 && canGasOff -> 0.0
            else -> pct.coerceIn(10.0, 100.0)
        }
        if (gasJob?.isActive == true) return
        gasJob = viewModelScope.launch {
            val wait = 500 - (PortentaClient.now() - lastGasSent)
            if (wait > 0) delay(wait)
            lastGasSent = PortentaClient.now()
            val v = r1(pendingGas)
            val r = client.command("gas_set") { put("pct", v) }
            if (!r.ok) toast(Texts.err(r.err, r.msg))
        }
    }

    /**
     * Měnič. Míchač a chlazení (chladicí ventilátor) jsou samostatné, jediná vazba: spuštění míchače
     * spustí i chlazení na 100 %, když stojí (API 15.4). Hlídá to Portenta; aplikace pošle chlazení
     * sama předem, aby vazba platila i se starším firmwarem. Vypnutí chlazení míchač nezastaví.
     */
    fun setVfd(i: Int, pct: Int) = viewModelScope.launch {
        val cmdOf = { k: Int -> status.value?.vfd?.getOrNull(k)?.cmd ?: 0.0 }
        if (i == 2 && pct > 0 && cmdOf(2) <= 0.0 && cmdOf(3) <= 0.0) {
            val f = client.command("vfd_set") { put("vfd", 3); put("pct", 100) }
            if (!f.ok) toast("Chlazení: ${Texts.err(f.err, f.msg)}")
        }
        val r = client.command("vfd_set") { put("vfd", i); put("pct", pct) }
        if (!r.ok) toast(Texts.err(r.err, r.msg))
    }

    private val vfdPending = IntArray(4) { -1 }
    private val vfdJobs = arrayOfNulls<Job>(4)
    private val vfdLastSent = LongArray(4)

    /** Buben / odtah z posuvníku: nejvýš 2× za sekundu a vždy poslední hodnota (API 3.2). */
    fun setVfdSlider(i: Int, pct: Int) {
        vfdPending[i] = pct
        if (vfdJobs[i]?.isActive == true) return
        vfdJobs[i] = viewModelScope.launch {
            val wait = 500 - (PortentaClient.now() - vfdLastSent[i])
            if (wait > 0) delay(wait)
            vfdLastSent[i] = PortentaClient.now()
            val v = vfdPending[i]
            val r = client.command("vfd_set") { put("vfd", i); put("pct", v) }
            if (!r.ok) toast(Texts.err(r.err, r.msg))
        }
    }

    /** Posun značky v grafu o [delta] s (jen v aplikaci, Portenta se nemění). */
    fun shiftMark(m: cz.prazicka.data.Mark, delta: Double) {
        if (!c.recorder.shiftMark(m, delta)) toast("Značku se nepodařilo posunout")
    }
    fun heatStart() = cmd("heat_start")

    /**
     * Ruční pražení z dialogu: cílová teplota (PID ji drží od zapálení, API 1.4), předehřev s výdrží
     * (počítá aplikace) a volba záznamu.
     */
    fun manualStart(sp: Double, record: Boolean, preheatMin: Int = 0) {
        val target = r1(sp.coerceIn(50.0, 260.0))
        val hold = preheatMin.coerceIn(0, 60)
        c.settings.update { it.copy(lastManualSp = target, lastManualPreheatMin = hold) }
        lastTarget = target
        val hasPid = client.hello?.has("pid") == true
        if (!hasPid) toast("Firmware zatím neumí PID – pražení začne s ručním plynem")
        val st = status.value
        if (st != null && st.state == RoasterState.RUNNING && st.roast?.running != true) {
            // hořák už hoří (Zapálit bez pražení): automat převezme předehřev, bez nového zapalování (API 15.5)
            viewModelScope.launch {
                if (hasPid) {
                    val a = client.command("sp_set") { put("bt", target) }
                    val b = if (a.ok) client.command("mode_set") { put("mode", "pid") } else a
                    if (!b.ok) { toast(Texts.err(b.err, b.msg)); return@launch }
                }
                c.recorder.beginRoastWhileHeating(record)
                if (hold > 0 && hasPid) c.preheat.start(target, hold * 60)
            }
            return
        }
        c.recorder.nextManualChoice = record
        viewModelScope.launch {
            spinUpForIgnition()
            val r = client.command("heat_start") { if (hasPid) put("sp", target) }
            if (!r.ok) {
                c.recorder.nextManualChoice = null
                toast(Texts.err(r.err, r.msg))
            } else {
                c.recorder.markAtStart("preheat")
                if (hold > 0 && hasPid) c.preheat.start(target, hold * 60)
            }
        }
    }

    /**
     * Před zapálením rozjede buben a odtah na rychlosti z Nastavení a počká, až se roztočí (Portenta pak
     * jejich rychlost nemění, API 8.2). Nejvýš 8 s – interlock pak ohlídá Portenta.
     */
    private suspend fun spinUpForIgnition() {
        val st = settings.value
        for ((i, pct) in listOf(0 to st.igniteDrumPct, 1 to st.igniteExhaustPct)) {
            val a = client.command("vfd_set") { put("vfd", i); put("pct", pct.coerceIn(10, 100)) }
            if (!a.ok) toast("${Texts.vfdNames[i]}: ${Texts.err(a.err, a.msg)}")
        }
        val deadline = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < deadline) {
            val v = status.value?.vfd
            if ((v?.getOrNull(0)?.pct ?: 0.0) >= 9.0 && (v?.getOrNull(1)?.pct ?: 0.0) >= 9.0) break
            kotlinx.coroutines.delay(200)
        }
    }

    /**
     * Zapálit hořák bez pražení (standby, API 15.5): buben a odtah podle Nastavení, `heat_start` bez cíle
     * (plyn ručně), bez záznamu, bez předehřevu. Pražení se pak spustí za hoření.
     */
    fun igniteOnly(auto: Boolean = false, temp: Double? = null) = viewModelScope.launch {
        // ručně: strop (nebo bez stropu) nastavit předem – v READY platí od zapálení (API 8.4a)
        if (!auto && canCeiling) {
            val a = client.command("ceiling_set") { if (temp == null) put("bt", JsonNull) else put("bt", r1(temp.coerceIn(50.0, 260.0))) }
            if (!a.ok) toast("Strop: ${Texts.err(a.err, a.msg)}")
        }
        val sp = if (auto && hasPid && temp != null) r1(temp.coerceIn(50.0, 260.0)) else null
        if (auto && sp != null) c.settings.update { it.copy(lastManualSp = sp) }
        c.recorder.nextManualChoice = false
        spinUpForIgnition()
        val r = client.command("heat_start") { if (sp != null) put("sp", sp) }
        if (!r.ok) { c.recorder.nextManualChoice = null; toast(Texts.err(r.err, r.msg)) }
        else toast(
            if (sp != null) "Zapaluji – automat pak drží ${fmt0(sp)} °C, pražení spustíš tlačítkem Spustit pražení"
            else "Zapaluji – plyn pak řídíš táhlem, pražení spustíš tlačítkem Spustit pražení"
        )
    }

    /** Nastavená teplota vedle aktuální: v automatu cíl (`sp_set`), v ručním režimu měkký strop (`ceiling_set`). */
    /** Poslední cíl automatu nastavený obsluhou (pro návrat na automat během předehřevu). */
    private var lastTarget: Double? = null

    fun setTarget(bt: Double) = viewModelScope.launch {
        lastTarget = r1(bt.coerceIn(50.0, 260.0))
        val r = client.command("sp_set") { put("bt", r1(bt.coerceIn(50.0, 260.0))) }
        if (!r.ok) toast(Texts.err(r.err, r.msg))
    }

    fun setCeiling(bt: Double?) = viewModelScope.launch {
        if (!canCeiling) { toast("Firmware zatím neumí měkký strop"); return@launch }
        val r = client.command("ceiling_set") { if (bt == null) put("bt", JsonNull) else put("bt", r1(bt.coerceIn(50.0, 260.0))) }
        if (!r.ok) toast(Texts.err(r.err, r.msg))
    }

    private var cfgJob: kotlinx.coroutines.Job? = null
    private var cfgPending: JsonObject? = null

    /**
     * Konfigurace řízení do Portenty s uložením do flash (API 8.4a). Změny z tlačítek se slučují (0,8 s)
     * a Portenta ukládá nejvýš 1× za 10 s – při `busy` aplikace počká a pošle poslední hodnoty znovu.
     */
    fun setCtrlCfg(algo: String? = null, onoffGas: Double? = null, offGas: Double? = null, hyst: Double? = null) {
        if (!canOnOff) { toast("Firmware zatím neumí bang-bang"); return }
        val cur = ctrlCfg.value ?: return
        val merged = cur.copy(
            algo = algo ?: cur.algo,
            onoffGas = onoffGas ?: cur.onoffGas,
            offGas = offGas ?: cur.offGas,
            hyst = hyst ?: cur.hyst,
            saved = false,
        )
        if (merged.offGas >= merged.onoffGas) { toast("Plyn vypnuto musí být menší než plyn zapnuto"); return }
        client.ctrlCfg.value = merged // hned ukázat, Portenta potvrdí zprávou ctrl_cfg
        cfgPending = buildJsonObject {
            put("algo", merged.algo); put("onoff_gas", merged.onoffGas); put("off_gas", merged.offGas); put("hyst", merged.hyst); put("save", true)
        }
        cfgJob?.cancel()
        cfgJob = viewModelScope.launch {
            kotlinx.coroutines.delay(800)
            repeat(3) {
                val body = cfgPending ?: return@launch
                val r = client.command("ctrl_cfg_set") { body.forEach { (k, v) -> put(k, v) } }
                if (r.ok) { cfgPending = null; client.query("ctrl_cfg_get"); return@launch }
                if (r.err != "busy") { toast(Texts.err(r.err, r.msg)); client.query("ctrl_cfg_get"); return@launch }
                kotlinx.coroutines.delay(10_500)
            }
        }
    }

    /** Návrat z ručního plynu na automat během předehřevu (před vsypáním): cíl předehřevu a `mode_set pid`. */
    fun backToAuto() = viewModelScope.launch {
        val target = lastTarget ?: c.preheat.ui.value?.target ?: settings.value.lastManualSp
        val a = client.command("sp_set") { put("bt", r1(target)) }
        val b = if (a.ok) client.command("mode_set") { put("mode", "pid") } else a
        toast(if (b.ok) "Předehřev zase řídí automat (${fmt0(target)} °C)" else Texts.err(b.err, b.msg))
    }

    /**
     * Vysypání při ručním pražení: hořák off a pražení i záznam končí (spec 4.1, API 1.16). Chlazení
     * a míchač se rozjedou podle Nastavení a běží, dokud je obsluha nevypne; buben a odtah běží dál.
     * Při výpadku spojení Portenta po 15 s zastaví všechny měniče (API bod 5).
     */
    private fun manualDrop() = viewModelScope.launch {
        val st = settings.value
        c.preheat.cancel()
        val r = client.command("heat_stop")
        if (!r.ok) { toast(Texts.err(r.err, r.msg)); return@launch }
        // nejdřív chlazení, pak míchač (spuštění míchače by chlazení zapnulo na 100 %, API 8.1)
        for ((i, pct) in listOf(3 to st.manualCoolfan, 2 to st.manualCooler)) {
            if (pct <= 0) continue
            val a = client.command("vfd_set") { put("vfd", i); put("pct", pct) }
            if (!a.ok) toast("${Texts.vfdNames[i]}: ${Texts.err(a.err, a.msg)}")
        }
        toast("Vysypáno – pražení skončilo, chlazení běží (vypneš ho na kartě Chlazení)")
    }

    fun resetGraph() {
        c.recorder.resetGraph()
        toast("Graf vynulován")
    }

    fun dismissSelftest() = c.selftest.dismiss()

    /** Návrat z ručního plynu k řízení teplotou. */
    fun followTemperature() = cmd("mode_set") { put("mode", "pid") }

    fun startRecordingNow() {
        toast(if (c.recorder.startNow()) "Záznam spuštěn" else "Záznam nejde spustit (neběží ohřev nebo už se zaznamenává)")
    }
    fun heatStop() = cmd("heat_stop", "Hořák vypnut")
    fun reignite() = cmd("reignite")
    fun restart() = cmd("restart")
    fun modeSet(m: String) = cmd("mode_set") { put("mode", m) }
    fun spSet(v: Double) = cmd("sp_set") { put("bt", r1(v)) }

    /** Značky, které zná jen aplikace (Portenta je nezná ani při receptuře). */
    private val localOnlyMarks = setOf("tp", "maillard", "maillard_end")

    /**
     * Plyn pro ruční pražení po vsypání (verze 0.2, spec 4.1, API 15.5). Výchozí „jako automat těsně
     * před vsypáním“ (poslední výstup PID), nebo pevná hodnota z Nastavení. Null = nic neposílat
     * (hořák nehoří). Logika je schválně na jednom místě – v dalších verzích se může změnit.
     */
    private fun gasAfterCharge(st: cz.prazicka.data.AppSettings, s: cz.prazicka.protocol.Status): Double? {
        if (s.state != RoasterState.RUNNING || !s.burner.power) return null
        val v = when (st.gasAfterCharge) {
            "fixed" -> st.gasAfterChargePct.toDouble()
            else -> s.ctrl.out ?: s.burner.gas ?: st.gasAfterChargePct.toDouble()
        }
        return r1(v.coerceIn(10.0, 100.0))
    }

    /** Vsypání = konec předehřevu: od teď vše ručně, aplikace převezme plyn jedním `gas_set`. */
    private fun takeOverGas() {
        val s = status.value ?: return
        // strop z předehřevu / standby neplatí pro pražení – obsluha si nastaví nový (API 8.4a)
        if (canCeiling && s.ctrl.ceiling != null) viewModelScope.launch { client.command("ceiling_set") { put("bt", JsonNull) } }
        if (s.ctrl.mode == "manual" && s.state == RoasterState.RUNNING) return
        val v = gasAfterCharge(settings.value, s) ?: return
        viewModelScope.launch {
            val r = client.command("gas_set") { put("pct", v) }
            if (!r.ok) toast("Plyn po vsypání: ${Texts.err(r.err, r.msg)}")
            else toast("Vsypáno – plyn ${fmt0(v)} %, dál řídíš ručně")
        }
    }

    /** Značka pražení: při receptuře přes Portentu, bez receptury jen do záznamu. Každá událost jen jednou. */
    fun roastMark(event: String) {
        val roast = status.value?.roast
        // jen značky tohoto ohřevu (živý buffer může mít i předchozí pražení)
        val marks = c.recorder.current.value?.marks
            ?: cz.prazicka.data.liveRun(c.recorder.live.value, c.recorder.liveMarks.value)?.marks ?: emptyList()
        if (event in RoastAnalysis.lapEvents && marks.any { it.event == event }) {
            toast("„${Texts.roastEvent(event)}“ už je zapsané – posuň ho klepnutím na značku v grafu, nebo smaž")
            return
        }
        if (event in localOnlyMarks) {
            if (!c.recorder.addLocalMark(event)) toast("Záznam neběží – značka je jen v grafu")
            return
        }
        if (roast != null && (roast.phase == "preheat" || roast.phase == "roast")) {
            cmd("roast_event") { put("event", event) }
        } else {
            if (event == "charge") {
                val p = c.preheat.ui.value
                if (p != null && p.phase != cz.prazicka.data.ManualPreheat.Phase.DONE) toast("Vsypáno před koncem předehřevu")
                c.preheat.charged()
                takeOverGas()
            }
            if (!c.recorder.addLocalMark(event)) toast("Záznam neběží – značka je jen v grafu")
            if (event == "drop") manualDrop()
        }
    }

    fun note(text: String) {
        if (!c.recorder.addLocalMark("note", text)) toast("Záznam neběží")
    }

    fun removeLastMark() {
        val m = c.recorder.removeLastMark()
        toast(if (m == null) "Není co smazat" else "Značka „${Texts.roastEvent(m.event)}“ smazána ze záznamu")
    }

    fun recipeLoad(r: Recipe, then: (() -> Unit)? = null) = viewModelScope.launch {
        if (!Features.RECIPE_START) { toast(RECIPE_START_OFF); return@launch }
        val json = r.toApiJson()
        RecipeValidator.validate(json)?.let { toast("Receptura: ${it.msg}"); return@launch }
        val res = client.command("recipe_load") { put("recipe", json) }
        if (!res.ok) { toast(Texts.err(res.err, res.msg)); return@launch }
        client.query("recipe_get")
        if (then == null) toast("Receptura „${r.name}“ nahrána do Portenty") else then()
    }

    fun recipeStart(r: Recipe) {
        if (!Features.RECIPE_START) { toast(RECIPE_START_OFF); return }
        val roast = status.value?.roast
        if (roast?.phase == "loaded" && roast.recipeId == r.id) {
            cmd("recipe_start", "Předehřev spuštěn")
        } else {
            recipeLoad(r) { cmd("recipe_start", "Předehřev spuštěn") }
        }
    }

    fun recipeEnd() = cmd("recipe_end")

    fun pidSet(kp: Double, ki: Double, kd: Double, save: Boolean) = cmd("pid_set", if (save) "PID uloženo trvale" else "PID nastaveno na zkoušku") {
        put("kp", kp); put("ki", ki); put("kd", kd); put("save", save)
    }

    /** API 1.6: s prohřátím bubnu (soak) se starým PID; spustit jde i z klidu (Portenta zapálí). */
    fun autotuneStart(sp: Double, low: Double, high: Double, cycles: Int, soakSp: Double, soakS: Int) = cmd("autotune_start", "Ladění zahájeno") {
        put("sp", sp); put("gas_low", low); put("gas_high", high); put("cycles", cycles)
        put("soak_sp", soakSp); put("soak_s", soakS)
    }

    fun autotuneAbort() = cmd("autotune_abort")
    fun refreshPid() = viewModelScope.launch { client.query("pid_get") }
    fun refreshDiag() = viewModelScope.launch {
        val (r, _) = client.query("get_diag")
        if (!r.ok) toast(Texts.err(r.err, r.msg))
    }

    // ------------------------------------------------------------ knihovny

    fun saveRecipe(r: Recipe) = viewModelScope.launch {
        val saved = c.recipes.save(r)
        openRecipeId.value = saved.id
        toast("Receptura uložena")
    }

    fun deleteRecipe(id: String) = viewModelScope.launch { c.recipes.delete(id) }

    fun saveRecord(r: RoastRecord) = viewModelScope.launch { c.records.save(r) }
    fun deleteRecord(id: String) = viewModelScope.launch { c.records.delete(id) }

    fun recipeFromRecord(r: RoastRecord, name: String, onDone: (String) -> Unit) = viewModelScope.launch {
        val recipe = RecipeFromRecord.build(r, name)
        if (recipe == null) { toast("Ze záznamu nejde recepturu sestavit (málo dat)"); return@launch }
        val err = RecipeValidator.validate(recipe.toApiJson())
        val saved = c.recipes.save(recipe)
        openRecipeId.value = saved.id
        toast(
            when {
                err != null -> "Receptura vytvořena – zkontroluj: ${err.msg}"
                r.chargeT == null -> "Receptura vytvořena, ale záznam nemá značku Vsypání – čas se počítá od začátku záznamu, zkontroluj ji"
                else -> "Receptura vytvořena"
            },
        )
        onDone(saved.id)
    }

    fun importData(recipes: List<Recipe>, records: List<RoastRecord>) = viewModelScope.launch {
        recipes.forEach { c.recipes.save(it) }
        records.forEach { c.records.save(it) }
        toast("Načteno: ${recipes.size} receptur, ${records.size} záznamů")
    }

    // ------------------------------------------------------------ nastavení a spojení

    fun updateSettings(f: (AppSettings) -> AppSettings) = c.settings.update(f)

    fun saveConnection(host: String, port: Int, token: String?, useSimulator: Boolean) {
        if (token != null) {
            if (token.isNotEmpty() && !SettingsStore.tokenValid(token)) {
                toast("Token musí mít 8–32 znaků bez mezer")
                return
            }
            c.settings.saveToken(token)
        }
        c.settings.update { it.copy(host = host.trim(), port = port, useSimulator = useSimulator) }
        c.connect()
    }

    fun hasToken() = c.settings.hasToken()
    fun reconnect() = c.connect()

    suspend fun discover(): DiscoveryResult? {
        val r = Discovery.find()
        if (r != null) c.settings.update { it.copy(host = r.host, port = r.port, lastFoundAt = System.currentTimeMillis()) }
        return r
    }

    // ------------------------------------------------------------ aktualizace

    fun checkUpdate(silent: Boolean = false) = viewModelScope.launch {
        _update.value = _update.value.copy(checking = true, error = null)
        try {
            val r = Updater.latest(BuildConfig.GITHUB_REPO, BuildConfig.IS_TEST)
            c.settings.update { it.copy(lastUpdateCheck = System.currentTimeMillis()) }
            val newer = r != null && Updater.isNewer(r.tag, BuildConfig.VERSION_NAME)
            _update.value = _update.value.copy(checking = false, latest = if (newer) r else null, upToDate = !newer)
            if (!silent && !newer) toast("Aplikace je aktuální")
        } catch (e: Exception) {
            _update.value = _update.value.copy(checking = false, error = e.message ?: "kontrola selhala")
        }
    }

    /** Balíček druhé varianty (provozní `cz.prazicka` / testovací `cz.prazicka.test`). */
    val otherVariantPackage: String get() =
        if (BuildConfig.IS_TEST) getApplication<Application>().packageName.removeSuffix(".test")
        else getApplication<Application>().packageName + ".test"

    fun otherVariantInstalled(): Boolean = try {
        getApplication<Application>().packageManager.getLaunchIntentForPackage(otherVariantPackage) != null
    } catch (_: Exception) { false }

    fun openOtherVariant() {
        val ctx = getApplication<Application>()
        val i = ctx.packageManager.getLaunchIntentForPackage(otherVariantPackage)
        if (i == null) { toast("Druhá varianta není nainstalovaná"); return }
        ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Přepnutí varianty (spec 8b): stáhne poslední vydání druhé větve (provozní = stabilní `vX.Y.Z` z `main`,
     * testovací = `vX.Y.Z-test.N` z `test`) a nabídne instalaci. Jsou to dvě samostatné aplikace vedle sebe.
     */
    fun switchVariant() = viewModelScope.launch {
        if (heating.value) { toast("Během ohřevu se aplikace nepřepíná"); return@launch }
        val toTest = !BuildConfig.IS_TEST
        val name = if (toTest) "testovací" else "provozní"
        try {
            _update.value = _update.value.copy(checking = true, error = null)
            val r = Updater.latest(BuildConfig.GITHUB_REPO, toTest)
            _update.value = _update.value.copy(checking = false)
            if (r == null) { toast("Pro $name variantu zatím není žádné vydání"); return@launch }
            _update.value = _update.value.copy(progress = 0f)
            val f = Updater.download(getApplication(), r) { p -> _update.value = _update.value.copy(progress = p) }
            _update.value = _update.value.copy(progress = null)
            toast("Instaluji $name variantu ${r.tag} – poběží vedle této aplikace")
            Updater.install(getApplication(), f)
        } catch (e: Exception) {
            _update.value = _update.value.copy(checking = false, progress = null, error = e.message ?: "stažení selhalo")
        }
    }

    fun downloadAndInstall() = viewModelScope.launch {
        if (heating.value) { toast("Během ohřevu se aktualizace neinstaluje"); return@launch }
        val info = _update.value.latest ?: return@launch
        try {
            _update.value = _update.value.copy(progress = 0f, error = null)
            val f = Updater.download(getApplication(), info) { p -> _update.value = _update.value.copy(progress = p) }
            _update.value = _update.value.copy(progress = null, file = f)
            Updater.install(getApplication(), f)
        } catch (e: Exception) {
            _update.value = _update.value.copy(progress = null, error = e.message ?: "stažení selhalo")
        }
    }

    // ------------------------------------------------------------ testovací nástroje

    fun silence(seconds: Int) {
        client.silenceUntil = PortentaClient.now() + seconds * 1000L
        toast("Aplikace ${seconds} s nic neodešle")
    }

    fun dropConnection() = client.dropConnection()
    fun setRxDelay(ms: Long) { client.rxDelayMs = ms }
    fun sendRaw(line: String) = viewModelScope.launch {
        if (!client.sendRaw(line.trim())) toast("Odeslání selhalo (nepřipojeno nebo potlačeno)")
    }

    companion object {
        const val RECIPE_START_OFF = "Spuštění receptur přijde v další verzi"
    }
}
