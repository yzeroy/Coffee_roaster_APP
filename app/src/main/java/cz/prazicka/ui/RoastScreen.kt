package cz.prazicka.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import cz.prazicka.data.RoastAnalysis
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.prazicka.AppViewModel
import cz.prazicka.data.Recipe
import cz.prazicka.net.LinkState
import cz.prazicka.protocol.RoasterState
import cz.prazicka.protocol.Status
import cz.prazicka.protocol.Texts
import cz.prazicka.protocol.fmt0
import cz.prazicka.protocol.fmt1
import cz.prazicka.protocol.mmss

@Composable
fun RoastScreen(vm: AppViewModel, go: (Screen) -> Unit) {
    val status by vm.status.collectAsState()
    val link by vm.link.collectAsState()
    val record by vm.currentRecord.collectAsState()
    val live by vm.live.collectAsState()
    val liveMarks by vm.liveMarks.collectAsState()
    val preheat by vm.manualPreheat.collectAsState()
    val manualCooling by vm.manualCooling.collectAsState()
    val portentaRecipeJson by vm.portentaRecipe.collectAsState()
    val settings by vm.settings.collectAsState()
    val connected = link is LinkState.Connected
    val s = if (connected) status else null
    val portentaRecipe = remember(portentaRecipeJson) { portentaRecipeJson?.let { Recipe.fromJson(it) } }
    var showStart by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var markMenu by remember { mutableStateOf<cz.prazicka.data.Mark?>(null) }
    // Bez záznamu ukazuje graf jen poslední ohřev (od zapálení), stejně jako záznam – zapnutí záznamu
    // během pražení tak graf nezmění. Mimo ohřev celý živý buffer.
    val heatRun = remember(live, liveMarks, record == null) { if (record == null) cz.prazicka.data.liveRun(live, liveMarks) else null }
    val shownMarks = record?.marks ?: heatRun?.marks ?: liveMarks
    val shownSamples = record?.samples ?: heatRun?.samples ?: live
    /** Posun značek živého grafu vůči výřezu [run] (pro posun značky v Recorderu). */
    val runT0 = heatRun?.t0 ?: 0.0
    // celkový čas pražení a stopky (od vsypání, každá událost je vynuluje; při předehřevu neběží)
    val clock = RoastAnalysis.clock(shownMarks, shownSamples.lastOrNull()?.t ?: 0.0)
    val dtr = RoastAnalysis.dtr(shownMarks, shownSamples.lastOrNull()?.t ?: 0.0)
    // proces pražení běží (ne jen hořák zapálený bez pražení – standby): spuštěné pražení, vsypání nebo záznam
    val process = s != null && s.state.heating &&
        (record != null || s.roast?.running == true || shownMarks.any { it.event == "preheat" || it.event == "charge" })
    val charged = shownMarks.any { it.event == "charge" }

    // Rozvržení podle velikosti obrazovky: nic s pevnou šířkou, panely jen s mezemi.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 900.dp
        val low = maxHeight < 620.dp
        val gap = if (compact || low) 8.dp else 12.dp
        val valuesW = (maxWidth * 0.22f).coerceIn(190.dp, 290.dp)
        // Lenovo Idea Tab Pro (TB373FU, 12,7", 2944 × 1840): na výšku má kolem 850 dp – táhla dostanou víc místa
        val bottomH = (maxHeight * 0.34f).coerceIn(196.dp, if (maxHeight > 760.dp) 300.dp else 260.dp)
        Column(Modifier.fillMaxSize().padding(if (compact) 10.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            Header(vm, s, link, record != null, preheat, compact, process, clock, dtr)

            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                // graf
                Panel(Modifier.weight(1f).fillMaxHeight()) {
                    val samples = shownSamples
                    val roast = s?.roast
                    val marks = shownMarks
                    val chargeT = record?.chargeT ?: run {
                        val t = roast?.t
                        val last = samples.lastOrNull()?.t
                        if (roast != null && t != null && last != null && (roast.phase == "roast" || roast.phase == "cooling")) last - t
                        else marks.lastOrNull { it.event == "charge" }?.t
                    }
                    val recipeOn = roast != null && (roast.phase == "roast" || roast.phase == "cooling") && portentaRecipe != null
                    val manualRoast = s != null && s.state.heating && roast?.running != true
                    val manualPreheat = preheat?.takeIf { manualRoast && it.phase != cz.prazicka.data.ManualPreheat.Phase.DONE }
                    Legend(roast?.phase == "preheat" || manualPreheat != null, recipeOn, settings.hiddenCurves, compact, onReset = if (manualRoast) ({ confirmReset = true }) else null)
                    RoastGraph(
                        samples = samples,
                        marks = marks,
                        chargeT = chargeT,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        recipeCurve = if (recipeOn) { t -> portentaRecipe!!.curveAt(t) } else null,
                        recipeEndT = portentaRecipe?.curve?.lastOrNull()?.t?.toDouble(),
                        bandTarget = if (roast?.phase == "preheat") portentaRecipe?.chargeBt else manualPreheat?.target,
                        hidden = settings.hiddenCurves,
                        onMarkTap = { m -> if (m.event != "note") markMenu = m },
                    )
                }
                ValuesPanel(vm, s, Modifier.width(valuesW).fillMaxHeight())
            }

            Row(Modifier.height(bottomH).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                ControlsCard(vm, s, process && !charged, Modifier.weight(1.25f).widthIn(max = 560.dp).fillMaxHeight())
                CoolingCard(vm, s, Modifier.width(if (compact) 150.dp else 180.dp).fillMaxHeight())
                EventsCard(vm, s, connected, shownMarks.map { it.event }, portentaRecipe, manualCooling, settings.hiddenEvents, preheat?.phase == cz.prazicka.data.ManualPreheat.Phase.DONE, process, onManualStart = { showStart = true }, go = go, modifier = Modifier.weight(1.3f).fillMaxHeight())
            }
        }
    }

    if (showStart) StartManualDialog(settings.lastManualSp, settings.lastManualPreheatMin, settings.recordManual, vm.client.hello?.has("pid") != false, onStart = { sp, rec, pre ->
        showStart = false
        vm.manualStart(sp, rec, pre)
    }, onCancel = { showStart = false })

    markMenu?.let { m ->
        AlertDialog(
            onDismissRequest = { markMenu = null },
            containerColor = C.surface,
            title = { Text("Posunout značku „${Texts.roastEvent(m.event)}“") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val ch = shownMarks.firstOrNull { it.event == "charge" }?.t
                    Text((if (ch != null) "Teď v čase ${mmss(m.t - ch)} od vsypání. " else "") + "Posun se projeví v grafu i v záznamu, Portenta se nemění.", color = C.muted, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(-60, -30, -10, 10, 30, 60).forEach { d ->
                            SecondaryButton(if (d > 0) "+$d s" else "$d s", {
                                vm.shiftMark(if (record == null) m.copy(t = m.t + runT0) else m, d.toDouble())
                                markMenu = m.copy(t = m.t + d)
                            }, Modifier.weight(1f), height = 48.dp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { markMenu = null }) { Text("Hotovo", color = C.bt, fontWeight = FontWeight.Bold) } },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = C.surface,
            title = { Text("Resetovat graf?") },
            text = {
                Text(
                    "Dosavadní průběh se z grafu smaže a čas začne znovu od nuly." +
                        (if (record != null) " Z běžícího záznamu se odstraní i část před resetem, záznam pokračuje dál." else "") +
                        " Na pražičku to nemá žádný vliv.",
                )
            },
            // ochrana proti náhodnému dotyku: tlačítko je potřeba držet 2 s
            confirmButton = { HoldButton("Podrž 2 s – resetovat") { confirmReset = false; vm.resetGraph() } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Zrušit", color = C.text, fontWeight = FontWeight.Bold) } },
        )
    }
}

@Composable
private fun Header(vm: AppViewModel, s: Status?, link: LinkState, recording: Boolean, preheat: cz.prazicka.data.ManualPreheat.Ui?, compact: Boolean, process: Boolean, clock: RoastAnalysis.Clock, dtr: RoastAnalysis.Dtr?) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val (label, bg, fg) = when {
            s == null -> Triple("Nepřipojeno", C.surface2, C.muted)
            s.state == RoasterState.HALTED -> Triple("Chyba", C.stop, Color.White)
            s.roast?.phase == "preheat" -> Triple("Předehřev", C.heatBg, C.btSoft)
            s.state == RoasterState.RUNNING && !process -> Triple("Hoří", C.heatBg, C.btSoft)
            s.state == RoasterState.RUNNING -> Triple("Pražení", C.bt, C.bg)
            s.state.heating -> Triple(s.state.label, C.heatBg, C.btSoft)
            s.state == RoasterState.READY -> Triple("Připraveno", C.okBg, C.okText)
            else -> Triple(s.state.label, C.surface2, C.muted)
        }
        Chip(label.uppercase(), fg, bg)
        Column(Modifier.weight(1f)) {
            val roast = s?.roast
            Text(
                when {
                    s == null -> "Bez spojení s Portentou"
                    roast != null && roast.running -> roast.recipe
                    s.state.heating && !process -> "Hořák zapálený – bez pražení"
                    s.state.heating -> "Ruční pražení"
                    roast?.phase == "loaded" -> "Nahraná receptura: ${roast?.recipe ?: ""}"
                    else -> "Pražička"
                },
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val manualPre = preheat?.takeIf { s != null && s.state.heating && roast?.running != true }
            Text(
                when {
                    s == null -> "Aplikace funguje i bez spojení – receptury, záznamy a nastavení"
                    roast?.phase == "preheat" && roast.preheatLeftS == null && !roast.chargeReady -> "Předehřev – ohřev na ${fmt0(s.ctrl.sp)} °C"
                    roast?.phase == "preheat" && !roast.chargeReady -> "Předehřev – výdrž na teplotě"
                    manualPre?.phase == cz.prazicka.data.ManualPreheat.Phase.HEATING -> "Předehřev – ohřev na ${fmt0(manualPre.target)} °C"
                    manualPre?.phase == cz.prazicka.data.ManualPreheat.Phase.HOLD -> "Předehřev – výdrž na ${fmt0(manualPre.target)} °C"
                    manualPre?.phase == cz.prazicka.data.ManualPreheat.Phase.DONE -> "Předehřev hotový – vsyp zrno"
                    roast != null && roast.running -> "Receptura · ${Texts.phase(roast.phase)} · ${Texts.mode(s.ctrl.mode)}"
                    s.state.heating && !process -> "Plyn řídíš táhlem · pražení spustíš tlačítkem Spustit pražení"
                    s.state == RoasterState.RUNNING && !s.burner.power -> "Plyn vypnutý – pražení běží dál"
                    s.state.heating && s.ctrl.mode == "pid" -> "Předehřev – teplotu drží PID"
                    s.state.heating && s.ctrl.mode == "manual" -> "Ruční pražení – plyn, buben a odtah řídíš táhly"
                    s.heatBlocked -> "Ohřev je po restartu zablokovaný"
                    else -> s.state.label
                },
                fontSize = 12.sp, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        val t = s?.roast?.t
        val preLeft = s?.roast?.preheatLeftS?.takeIf { s.roast?.phase == "preheat" }
            ?: preheat?.takeIf { s != null && s.state.heating && it.phase == cz.prazicka.data.ManualPreheat.Phase.HOLD }?.leftS
        if (preLeft != null) {
            Column(horizontalAlignment = Alignment.End) {
                Text("zbývá", color = C.btSoft, fontSize = 11.sp)
                Text(mmss(preLeft), fontFamily = Mono, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = C.btSoft)
            }
        } else {
            // celkový čas pražení od vsypání + stopky od poslední události (vynuluje je každá událost)
            val total = clock.total ?: t
            Column(horizontalAlignment = Alignment.End) {
                Text("celkem", color = C.muted, fontSize = 11.sp)
                Text(if (total != null) mmss(total) else "—", fontFamily = Mono, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            }
            // vývoj (DTR): podíl času od 1. cracku na celkovém čase od vsypání
            if (dtr != null) {
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(C.surface2).border(1.dp, C.bt, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text("vývoj · ${mmss(dtr.devS)}", color = C.btSoft, fontSize = 11.sp, maxLines = 1)
                    Text(String.format(java.util.Locale("cs"), "%.1f %%", dtr.pct), fontFamily = Mono, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = C.bt)
                }
            }
            if (clock.lap != null) {
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(C.heatBg).border(1.dp, C.ror, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text("od " + Texts.roastEvent(clock.lapFrom ?: "charge"), color = C.ror, fontSize = 11.sp, maxLines = 1)
                    Text(mmss(clock.lap), fontFamily = Mono, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = C.ror)
                }
            }
        }
        if (s != null && process && s.roast?.running != true) {
            if (recording) Chip("● Záznam", C.recFg, border = C.recBorder)
            else Box(Modifier.clickable { vm.startRecordingNow() }) { Chip("Bez záznamu · zapnout", C.muted, border = C.line) }
        }
        val (lt, lc) = when (link) {
            is LinkState.Connected -> (if (link.simulator) "Simulátor" else if (compact) "Spojeno" else "Spojeno · ${link.target}") to C.ok
            is LinkState.Connecting -> "Připojuji…" to C.warn
            is LinkState.Failed -> "Bez spojení" to C.danger
            LinkState.Replaced -> "Převzato" to C.warn
            LinkState.Idle -> "Nenastaveno" to C.faint
        }
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, C.line, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) { Dot(lc); Text(lt, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        if (s != null) {
            Chip(if (s.stop) "STOP OK" else "STOP!", if (s.stop) C.okText else C.dangerText, if (s.stop) C.okBg else C.dangerBg)
            Chip(if (s.psu) "PSU OK" else "PSU!", if (s.psu) C.okText else C.dangerText, if (s.psu) C.okBg else C.dangerBg)
            val igniting = s.burner.ignition || s.state == RoasterState.IGNITION_SEQUENCE
            val (ft, ffg, fbg) = when {
                igniting -> Triple("ZAPALOVÁNÍ", C.warnText, C.warnBg)
                else -> when (s.burner.flame) {
                1 -> Triple(if (compact) "PLAMEN" else "PLAMEN OK", C.okText, C.okBg)
                2 -> Triple("PLAMEN NOK", C.dangerText, C.dangerBg)
                else -> Triple("PLAMEN VYP", C.muted, C.surface2)
                }
            }
            Chip(ft, ffg, fbg)
            if (s.sim != null) Chip(if (compact) "SIM" else "SIMULACE", C.warn, border = C.warn)
        }
    }
    if (link is LinkState.Failed && !link.retrying) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.dangerBg).padding(10.dp)) {
            Text(link.reason, color = C.dangerText, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Legend(preheat: Boolean, recipe: Boolean, hidden: Set<String>, compact: Boolean, onReset: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().height(32.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(C.bt, "Zrno")
        if (Curves.SP !in hidden) LegendItem(C.sp, if (preheat) "Cíl předehřevu" else if (recipe) "Křivka receptury" else "Cíl")
        if (Curves.AIR !in hidden) LegendItem(C.air, "Okolí")
        if (Curves.EXH !in hidden) LegendItem(C.exh, "Odtah")
        if (Curves.ROR !in hidden) LegendItem(C.ror, "RoR")
        if (Curves.ROR_EXH !in hidden && !compact) LegendItem(C.exh.copy(alpha = 0.8f), "RoR odtahu")
        if (Curves.GAS !in hidden) LegendItem(C.gasFill, "Plyn", 10.dp)
        Spacer1()
        if (!compact) Text("min", color = C.muted, fontSize = 12.sp)
        if (onReset != null) SecondaryButton("↺ Reset grafu", onReset, height = 32.dp)
    }
}

@Composable
private fun LegendItem(color: Color, label: String, h: Dp = 3.dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.width(16.dp).height(h).background(color))
        Text(label, color = C.muted, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ValuesPanel(vm: AppViewModel, s: Status?, modifier: Modifier) {
    Panel(modifier.verticalScroll(rememberScrollState())) {
        Label("ZRNO")
        // aktuální teplota a vedle ní nastavená: v automatu cíl, v ručním režimu měkký strop (API 8.4a)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.weight(1f)) {
                // čtyři číslice (210,3) se nesmí zalomit – písmo se zmenší
                FitText(fmt1(s?.temps?.bt), 46.sp, Modifier.weight(1f, fill = false), color = C.bt, fontFamily = Mono, fontWeight = FontWeight.SemiBold, minSize = 24.sp)
                Text("°C", color = C.muted, fontSize = 18.sp, maxLines = 1, modifier = Modifier.padding(bottom = 10.dp, start = 4.dp))
            }
            SetTempBox(vm, s)
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.surface2).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("RoR", color = C.muted, fontSize = 13.sp)
            Spacer1()
            FitText(fmt1(s?.temps?.ror), 24.sp, Modifier.weight(1f, fill = false), color = C.ror, fontFamily = Mono, fontWeight = FontWeight.SemiBold, minSize = 14.sp)
            Text(" °C/min", color = C.muted, fontSize = 12.sp, maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ValueBox("Plyn", if (s?.burner?.power == true) fmt0(s?.burner?.gas) + " %" else "—", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ValueBox("Okolí", fmt1(s?.temps?.air), Modifier.weight(1f), color = C.airText)
            ValueBox("Odtah", fmt1(s?.temps?.exh), Modifier.weight(1f), color = C.exhText)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Plamen ", color = C.muted, fontSize = 13.sp)
            Text(
                if (s?.burner?.ignition == true) "zapaluje se" else when (s?.burner?.flame) { 1 -> "hoří"; 2 -> "selhal"; else -> "nehoří" },
                color = when (s?.burner?.flame) { 1 -> C.okText; 2 -> C.dangerText; else -> C.muted },
                fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
            )
        }
        // API 8.2: při vypnutém plynu reignite nejde – plyn se zapne táhlem
        SecondaryButton("Znovu zapálit", { vm.reignite() }, Modifier.fillMaxWidth(), enabled = s?.state == RoasterState.RUNNING && s.burner.power, height = 40.dp)
    }
}

/**
 * Nastavená teplota vedle aktuální. Automat (režim `pid`/`recipe`) = cíl, jinak měkký strop.
 * „–“ = bez stropu; klepnutí převezme aktuální teplotu zrna a otevře okno pro změnu.
 */
@Composable
private fun SetTempBox(vm: AppViewModel, s: Status?) {
    var dialog by remember { mutableStateOf(false) }
    val auto = s != null && s.state.heating && s.ctrl.mode != "manual"
    val value = if (auto) s?.ctrl?.sp else s?.ctrl?.ceiling
    val hold = !auto && s?.ctrl?.ceilingHold == true
    val available = if (auto) vm.hasPid && s?.ctrl?.mode == "pid" else vm.canCeiling
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).background(if (hold) C.warnBg else C.surface2)
            .border(1.dp, if (hold) C.warn else C.line, RoundedCornerShape(10.dp))
            .clickable(enabled = s != null) { if (available) dialog = true else vm.toast(if (auto) "Cíl receptury se nemění" else "Firmware zatím neumí měkký strop") }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            when { auto -> "cíl"; hold -> "strop · plyn stažen"; else -> "strop" },
            color = if (hold) C.warnText else C.muted, fontSize = 11.sp, maxLines = 1,
        )
        Text(
            if (value == null) "–" else "${fmt0(value)} °C",
            fontFamily = Mono, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            color = if (!available) C.disabled else if (auto) C.sp else C.text,
        )
    }
    if (dialog) {
        val start = value ?: s?.temps?.bt ?: 200.0
        SetTempDialog(
            title = if (auto) "Cíl automatu" else "Měkký strop",
            hint = if (auto) "Teplotu zrna drží automat (PID nebo bang-bang podle Nastavení)."
            else "Po dosažení stropu Portenta stáhne plyn, pod strop − hystereze ho vrátí.",
            initial = Math.round(start).toDouble().coerceIn(50.0, 260.0),
            allowClear = !auto,
            onSet = { v -> if (auto) vm.setTarget(v) else vm.setCeiling(v); dialog = false },
            onClear = { vm.setCeiling(null); dialog = false },
            onClose = { dialog = false },
        )
    }
}

@Composable
private fun SetTempDialog(title: String, hint: String, initial: Double, allowClear: Boolean, onSet: (Double) -> Unit, onClear: () -> Unit, onClose: () -> Unit) {
    var v by remember { mutableDoubleStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = C.surface,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(hint, color = C.muted, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SecondaryButton("−5", { v = (v - 5).coerceIn(50.0, 260.0) }, height = 44.dp)
                    SecondaryButton("−1", { v = (v - 1).coerceIn(50.0, 260.0) }, height = 44.dp)
                    Text("${fmt0(v)} °C", fontFamily = Mono, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    SecondaryButton("+1", { v = (v + 1).coerceIn(50.0, 260.0) }, height = 44.dp)
                    SecondaryButton("+5", { v = (v + 5).coerceIn(50.0, 260.0) }, height = 44.dp)
                }
                if (allowClear) SecondaryButton("Bez stropu (–)", onClear, Modifier.fillMaxWidth(), height = 40.dp)
            }
        },
        confirmButton = { TextButton(onClick = { onSet(v) }) { Text("Nastavit", color = C.bt, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit", color = C.muted) } },
    )
}

/** Dialog Zapálit (standby): ručně se stropem (nebo bez), nebo automat s cílem. Bez záznamu. */
@Composable
private fun IgniteDialog(vm: AppViewModel, lastSp: Double, currentBt: Double?, onClose: () -> Unit) {
    var auto by remember { mutableStateOf(false) }
    var ceilingOn by remember { mutableStateOf(false) }
    var ceiling by remember { mutableDoubleStateOf(Math.round(currentBt ?: 200.0).toDouble().coerceIn(50.0, 260.0)) }
    var target by remember { mutableDoubleStateOf(lastSp) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = C.surface,
        title = { Text("Zapálit – bez pražení") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Segmented(
                    listOf("manual" to "Ručně", "auto" to "Automat"),
                    if (auto) "auto" else "manual",
                    { auto = it == "auto" && vm.hasPid; if (it == "auto" && !vm.hasPid) vm.toast("Firmware zatím neumí automat (PID)") },
                    Modifier.fillMaxWidth(),
                )
                if (auto) {
                    Text("Automat drží cíl (PID nebo bang-bang podle Nastavení).", color = C.muted, fontSize = 13.sp)
                    TempRow("Cíl", target) { target = it }
                } else {
                    Text("Plyn řídíš táhlem. Měkký strop po dosažení stáhne plyn.", color = C.muted, fontSize = 13.sp)
                    if (vm.canCeiling) {
                        Segmented(listOf("off" to "Bez stropu (–)", "on" to "Se stropem"), if (ceilingOn) "on" else "off", { ceilingOn = it == "on" }, Modifier.fillMaxWidth())
                        if (ceilingOn) TempRow("Strop", ceiling) { ceiling = it }
                    } else {
                        Text("Firmware zatím neumí měkký strop.", color = C.muted, fontSize = 12.sp)
                    }
                }
                Text("Buben a odtah se rozjedou na rychlosti z Nastavení. Nic se nezaznamenává.", color = C.muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.igniteOnly(auto, if (auto) target else if (ceilingOn && vm.canCeiling) ceiling else null)
                onClose()
            }) { Text("Zapálit", color = C.bt, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit", color = C.muted) } },
    )
}

@Composable
private fun TempRow(label: String, value: Double, onChange: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, fontSize = 14.sp, modifier = Modifier.width(48.dp))
        SecondaryButton("−5", { onChange((value - 5).coerceIn(50.0, 260.0)) }, height = 40.dp)
        Text("${fmt0(value)} °C", fontFamily = Mono, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        SecondaryButton("+5", { onChange((value + 5).coerceIn(50.0, 260.0)) }, height = 40.dp)
    }
}

/** Hodnota táhla po 5 %: pod 10 % jen 0 (je-li povolená), jinak nejméně 10. */
private fun snap5(v: Float, allowZero: Boolean): Int {
    val r = (Math.round(v / 5f) * 5).coerceIn(0, 100)
    return when {
        r >= 10 -> r
        allowZero && r < 5 -> 0
        allowZero -> 10
        else -> 10
    }
}

/** Další hodnota tlačítkem −/+ (krok 5 %). */
private fun step5(cur: Int, d: Int, allowZero: Boolean): Int {
    val base = (Math.round(cur / 5f) * 5)
    val n = base + d
    return when {
        n >= 10 -> n.coerceAtMost(100)
        d < 0 -> if (allowZero) 0 else 10
        else -> 10
    }
}

/**
 * Ruční ovládání (verze 0.2, spec 4.1): vodorovná táhla Plyn, Buben, Odtah pod sebou, krok 5 %, tlačítka −/+.
 * Hodnota se posílá nejvýš 2× za sekundu a po puštění vždy poslední (API 3.2).
 */
@Composable
private fun ControlsCard(vm: AppViewModel, s: Status?, preheating: Boolean, modifier: Modifier) {
    val running = s?.state == RoasterState.RUNNING
    val heating = s?.state?.heating == true
    val canVfd = s != null && (s.state == RoasterState.READY || s.state == RoasterState.RUNNING)
    val gasOff = vm.canGasOff
    val burnerOff = running && s?.burner?.power == false
    val auto = running && s?.ctrl?.mode != "manual"
    Panel(modifier.verticalScroll(rememberScrollState()), padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Ovládání")
            Spacer1()
            Label(
                when {
                    burnerOff -> "plyn vypnutý – pražení běží dál"
                    auto -> "předehřev drží automat · posunutím plynu převezmeš ručně"
                    running -> if (gasOff) "ručně · plyn úplně vlevo = vypnout" else "ručně"
                    else -> ""
                },
                color = if (burnerOff) C.dangerText else C.muted,
            )
        }
        // během předehřevu (před vsypáním) jde ruční plyn vrátit zpět na automat
        if (preheating && running && !auto && !burnerOff && vm.hasPid) {
            SecondaryButton("Zpět na automat předehřevu", { vm.backToAuto() }, Modifier.fillMaxWidth(), color = C.bt, border = C.bt, height = 40.dp)
        }
        val gasActual = if (burnerOff) 0 else Math.round((s?.burner?.gas ?: 0.0).toFloat())
        ControlSlider(
            label = "Plyn",
            actual = gasActual,
            valueText = { v -> if (!running && !burnerOff) "—" else if (v == 0) "VYP" else "$v %" },
            sub = null,
            allowZero = gasOff,
            enabled = running,
            accent = if (auto) C.muted else C.gas,
            onSet = { v -> vm.setGas(v.toDouble()) },
        )
        for (i in 0..1) {
            val v = s?.vfd?.getOrNull(i)
            ControlSlider(
                label = Texts.vfdNames[i],
                actual = Math.round((v?.cmd ?: 0.0).toFloat()),
                valueText = { x -> if (x == 0) "STOP" else "$x %" },
                sub = when {
                    v == null -> null
                    v.pct == null -> "neodpovídá"
                    else -> "skut. ${fmt0(v.pct)} %" + (v.rpm?.let { " · ${fmt0(it)} ot/min" } ?: "")
                },
                subDanger = v != null && v.pct == null,
                allowZero = !heating,
                enabled = canVfd,
                accent = C.text,
                onSet = { x -> vm.setVfdSlider(i, x) },
            )
        }
    }
}

@Composable
private fun ControlSlider(
    label: String,
    actual: Int,
    valueText: (Int) -> String,
    sub: String?,
    allowZero: Boolean,
    enabled: Boolean,
    accent: Color,
    onSet: (Int) -> Unit,
    subDanger: Boolean = false,
) {
    // hodnota, kterou obsluha právě nastavila, se ukazuje, dokud ji nepotvrdí status (nejvýš 2 s)
    var local by remember { mutableIntStateOf(actual) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    val recent = System.currentTimeMillis() - touchedAt < 2000 && local != actual
    val shown = if (recent) local else actual
    val min = if (allowZero) 0 else 10
    fun set(v: Int) { local = v; touchedAt = System.currentTimeMillis(); onSet(v) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.width(92.dp)) {
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
            Text(
                valueText(shown), fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                color = if (enabled && shown == 0 && label == "Plyn") C.dangerText else if (enabled) C.text else C.muted,
            )
        }
        StepBtn("−", enabled) { set(step5(shown, -5, allowZero)) }
        Column(Modifier.weight(1f)) {
            Slider(
                value = shown.toFloat().coerceIn(min.toFloat(), 100f),
                onValueChange = { v -> val x = snap5(v, allowZero); if (x != local || !recent) set(x) },
                onValueChangeFinished = { onSet(local) },
                valueRange = min.toFloat()..100f,
                steps = (100 - min) / 5 - 1,
                enabled = enabled,
                modifier = Modifier.height(34.dp),
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = C.surface3),
            )
            if (sub != null) Text(sub, color = if (subDanger) C.dangerText else C.muted, fontSize = 11.sp, maxLines = 1)
        }
        StepBtn("+", enabled) { set(step5(shown, 5, allowZero)) }
    }
}

@Composable
private fun StepBtn(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.width(44.dp).height(44.dp).clip(RoundedCornerShape(10.dp)).background(C.surface2)
            .border(1.dp, C.line, RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) C.text else C.disabled, fontWeight = FontWeight.Bold, fontSize = 20.sp) }
}

/** Míchač a Chlazení: samostatné, spuštění míchače zapne i chlazení (API 15.4). */
@Composable
private fun CoolingCard(vm: AppViewModel, s: Status?, modifier: Modifier) {
    var edit by remember { mutableStateOf<Int?>(null) }
    Panel(modifier.verticalScroll(rememberScrollState()), padding = 12.dp) {
        SectionTitle("Chlazení")
        for (i in listOf(3, 2)) {
            val v = s?.vfd?.getOrNull(i)
            val pct = v?.pct
            val cmd = v?.cmd ?: 0.0
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (cmd > 0) C.coolBg else C.surface2)
                    .border(1.dp, C.line, RoundedCornerShape(10.dp)).clickable(enabled = s != null) { edit = i }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(Texts.vfdNames[i], fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(
                    when {
                        v == null -> "—"
                        pct == null -> "neodpovídá"
                        cmd <= 0.0 -> "stojí"
                        else -> "${fmt0(cmd)} % · skut. ${fmt0(pct)} %"
                    },
                    fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    color = if (v != null && pct == null) C.dangerText else C.text,
                )
            }
        }
        Label("Klepnutím nastavit")
    }
    edit?.let { i ->
        VfdDialog(i, s?.vfd?.getOrNull(i)?.cmd ?: 0.0, onSet = { vm.setVfd(i, it); edit = null }, onClose = { edit = null })
    }
}

@Composable
private fun VfdDialog(i: Int, current: Double, onSet: (Int) -> Unit, onClose: () -> Unit) {
    var v by remember { mutableIntStateOf(snap5(current.toFloat(), true)) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = C.surface,
        title = { Text(Texts.vfdNames[i]) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StepBtn("−", true) { v = step5(v, -5, true) }
                    Text(if (v == 0) "STOP" else "$v %", fontFamily = Mono, fontSize = 32.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    StepBtn("+", true) { v = step5(v, 5, true) }
                }
                Slider(value = v.toFloat(), onValueChange = { v = snap5(it, true) }, valueRange = 0f..100f, steps = 19)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 30, 50, 80, 100).forEach { q ->
                        SecondaryButton(if (q == 0) "STOP" else "$q", { v = q }, Modifier.weight(1f), height = 40.dp)
                    }
                }
                if (i == 2) Text("Spuštění míchače zapne i chlazení na 100 %, když stojí.", color = C.muted, fontSize = 12.sp)
                if (i == 3) Text("Chlazení i míchač mohou běžet každý zvlášť – vypnutí chlazení míchač nezastaví.", color = C.muted, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onSet(v) }) { Text("Nastavit", color = C.bt, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit", color = C.muted) } },
    )
}

private val markEvents = listOf(
    "charge" to "Vsypání", "tp" to "Obrat", "maillard" to "Maillard", "maillard_end" to "Konec Maillarda",
    "fc_start" to "1. crack", "fc_end" to "Konec 1. cracku", "sc_start" to "2. crack", "drop" to "Vysypání",
)

@Composable
private fun EventsCard(
    vm: AppViewModel,
    s: Status?,
    connected: Boolean,
    doneMarks: List<String>,
    portentaRecipe: Recipe?,
    manualCooling: Boolean,
    hiddenEvents: Set<String>,
    preheatDone: Boolean,
    process: Boolean,
    onManualStart: () -> Unit,
    go: (Screen) -> Unit,
    modifier: Modifier,
) {
    var confirmDrop by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    var igniteOpen by remember { mutableStateOf(false) }
    if (igniteOpen) IgniteDialog(vm, vm.settings.value.lastManualSp, s?.temps?.bt) { igniteOpen = false }
    val roast = s?.roast
    val idle = s == null || !s.state.heating
    // hořák zapálený bez pražení (standby)
    val standby = s != null && s.state.heating && !process

    Panel(modifier, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(if (idle) "Spustit" else "Události")
            Spacer1()
            // fáze pražení – tady je víc vidět než pod tlačítkem Znovu zapálit
            val phaseText = when {
                roast != null && roast.running -> Texts.phase(roast.phase)
                standby -> "Hořák bez pražení"
                s != null && s.state.heating -> if (doneMarks.contains("charge")) "Pražení" else "Předehřev"
                else -> null
            }
            if (phaseText != null) Chip("Fáze: $phaseText", C.btSoft, C.heatBg)
        }
        when {
            !connected -> {
                Text("Bez spojení s Portentou. Receptury, záznamy a nastavení fungují i tak.", color = C.muted)
                SecondaryButton("Otevřít nastavení připojení", { go(Screen.Settings) })
            }
            s != null && s.heatBlocked && s.state == RoasterState.READY -> {
                Text("Po restartu z chyby je ohřev zablokovaný. Potvrď, že je pražička v pořádku.", color = C.warnText)
                PrimaryButton("Odblokovat ohřev", { vm.heatStop() }, Modifier.fillMaxWidth(), container = C.warn)
            }
            standby -> {
                Text("Hořák hoří bez pražení – plyn řídíš táhlem. Nic se nezaznamenává.", color = C.btSoft)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigAction("Spustit pražení", "automat převezme předehřev", C.bt, C.bg, s?.state == RoasterState.RUNNING, Modifier.weight(1f), onManualStart)
                    BigAction("Vypnout hořák", "bez pražení", C.surface3, C.text, true, Modifier.weight(0.7f)) { vm.heatStop() }
                }
            }
            idle -> {
                val ready = s?.state == RoasterState.READY
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigAction("Spustit pražení", "předehřev drží automat, od vsypání ručně", C.bt, C.bg, ready, Modifier.weight(1f), onManualStart)
                    BigAction("Zapálit", "jen hořák, ručně nebo automat", C.surface3, C.text, ready, Modifier.weight(0.7f)) { igniteOpen = true }
                    if (cz.prazicka.Features.RECIPE_START) {
                        val loaded = roast?.phase == "loaded" && portentaRecipe != null
                        BigAction(
                            "Receptura",
                            if (loaded) "${roast?.recipe} · nahraná" else "vybrat v knihovně",
                            C.surface3, C.text, ready || !loaded, Modifier.weight(0.7f),
                        ) { if (loaded && ready) vm.recipeStart(portentaRecipe!!) else go(Screen.Recipes) }
                    }
                }
                if (!ready && s != null) Text("Spustit jde jen ve stavu Připraveno (teď: ${s.state.label}).", color = C.muted, fontSize = 12.sp)
            }
            else -> {
                // vše zapisuje obsluha (verze 0.2 nic nezapisuje sama); 2. crack jde v Nastavení skrýt
                val charged = doneMarks.contains("charge")
                // skrytá tlačítka (Nastavení → Tlačítka událostí); vsypání a vysypání jsou vždy
                val items = markEvents.filter { it.first !in hiddenEvents || it.first == "charge" || it.first == "drop" }.map { (k, l) -> Triple(k, l, doneMarks.contains(k)) }
                // typ seznamu výslovně, aby lambdy byly @Composable (jinak je překladač odvodí jako obyčejné funkce)
                val buttons = ArrayList<@Composable (Modifier) -> Unit>()
                items.forEach { (key, label, done) ->
                    buttons.add { m ->
                        val hot = key == "charge" && (roast?.chargeReady == true || preheatDone)
                        MarkButton(label, if (done) "✓" else "", done, hot, m, enabled = key == "charge" || charged) {
                            if (key == "drop") confirmDrop = true else vm.roastMark(key)
                        }
                    }
                }
                buttons.add { m -> MarkButton("Poznámka", "", false, false, m) { noteOpen = true } }
                buttons.add { m -> MarkButton("Smazat značku", "poslední", false, false, m) { vm.removeLastMark() } }
                val cols = (buttons.size + 1) / 2
                for (row in 0..1) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (col in 0 until cols) {
                            val idx = row * cols + col
                            if (idx < buttons.size) buttons[idx](Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    if (confirmDrop) {
        val recipe = roast?.phase == "roast"
        AlertDialog(
            onDismissRequest = { confirmDrop = false },
            containerColor = C.surface,
            title = { Text("Vysypáno?") },
            text = {
                Text(
                    if (recipe) "Portenta vypne hořák a receptura skončí. Záznam se uloží."
                    else "Hořák se vypne, pražení skončí a záznam se uloží. Chlazení a míchač se rozjedou podle Nastavení a poběží, dokud je nevypneš na kartě Chlazení. Buben a odtah poběží dál.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmDrop = false; vm.roastMark("drop") }) { Text("Vysypáno", color = C.bt, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { confirmDrop = false }) { Text("Zpět", color = C.muted) } },
        )
    }
    if (noteOpen) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { noteOpen = false },
            containerColor = C.surface,
            title = { Text("Poznámka do záznamu") },
            text = { Field(text, { text = it }, "Text", Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { noteOpen = false; vm.note(text) }) { Text("Uložit", color = C.bt) } },
            dismissButton = { TextButton(onClick = { noteOpen = false }) { Text("Zrušit", color = C.muted) } },
        )
    }
}

@Composable
private fun BigAction(title: String, sub: String, bg: Color, fg: Color, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(if (enabled) bg else C.surface2)
            .clickable(enabled = enabled, onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, color = if (enabled) fg else C.disabled, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(sub, color = if (enabled) fg.copy(alpha = 0.8f) else C.disabled, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MarkButton(label: String, sub: String, done: Boolean, hot: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val bg = when { hot -> C.bt; done || !enabled -> C.surface2; else -> C.surface3 }
    val fg = when { hot -> C.bg; !enabled -> C.disabled; done -> C.muted; else -> C.text }
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(bg)
            .border(1.dp, if (hot) C.bt else C.line, RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
        if (sub.isNotEmpty()) Text(sub, color = fg, fontSize = 11.sp, fontFamily = Mono)
    }
}

@Composable
private fun StartManualDialog(lastSp: Double, lastPreheatMin: Int, recordDefault: Boolean, pidAvailable: Boolean, onStart: (Double, Boolean, Int) -> Unit, onCancel: () -> Unit) {
    var sp by remember { mutableDoubleStateOf(lastSp.coerceIn(50.0, 260.0)) }
    var rec by remember { mutableStateOf(recordDefault) }
    var pre by remember { mutableIntStateOf(lastPreheatMin.coerceIn(0, 60)) }
    Modal(border = C.bt, width = 580.dp) {
        Text("Spustit pražení", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(
            if (pidAvailable) "Po zapálení drží teplotu předehřevu PID. Vsypáním přejdeš na úplně ruční pražení – plyn, buben a odtah řídíš táhly."
            else "Firmware zatím neumí PID – pražení začne s ručním plynem.",
            color = C.muted,
        )
        if (pidAvailable) {
            Label("Teplota předehřevu (zrno)", size = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(-5.0, -1.0).forEach { d -> BigStep(if (d == -5.0) "−5" else "−1") { sp = (sp + d).coerceIn(50.0, 260.0) } }
                Box(
                    Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(12.dp)).background(C.bg).border(1.dp, C.bt, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) { Text("${fmt0(sp)} °C", fontFamily = Mono, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = C.bt) }
                listOf(1.0, 5.0).forEach { d -> BigStep(if (d == 5.0) "+5" else "+1") { sp = (sp + d).coerceIn(50.0, 260.0) } }
            }
            Label("Předehřev – výdrž na teplotě (prohřátí bubnu)", size = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BigStep("−1") { pre = (pre - 1).coerceIn(0, 60) }
                Box(
                    Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(12.dp)).background(C.bg).border(1.dp, C.line, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) { Text(if (pre == 0) "bez předehřevu" else "$pre min", fontFamily = Mono, fontSize = if (pre == 0) 20.sp else 30.sp, fontWeight = FontWeight.SemiBold) }
                BigStep("+1") { pre = (pre + 1).coerceIn(0, 60) }
                BigStep("+5") { pre = (pre + 5).coerceIn(0, 60) }
            }
            Label(if (pre > 0) "Z pokojové teploty na ${fmt0(sp)} °C, pak $pre min výdrž. Teprve potom se objeví výzva ke vsypání." else "Výzva ke vsypání se neobjeví – vsypání zadáš tlačítkem.")
        }
        Label("Zaznamenat toto pražení?", size = 13.sp)
        Segmented(listOf("yes" to "Ano, zaznamenat", "no" to "Ne"), if (rec) "yes" else "no", { rec = it == "yes" }, Modifier.fillMaxWidth(), height = 50.dp)
        Label("Výchozí odpověď nastavíš v Nastavení. Záznam jde zapnout i později během pražení.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(if (pre > 0) "Spustit předehřev" else "Spustit", { onStart(sp, rec, if (pidAvailable) pre else 0) }, Modifier.weight(1f), container = C.bt, height = 58.dp)
            SecondaryButton("Zrušit", onCancel, height = 58.dp)
        }
        Label("Buben a odtah se rozjedou na výchozí rychlost, pokud stojí. Pak kontrola a zapálení.")
    }
}

@Composable
private fun BigStep(text: String, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 60.dp, height = 64.dp).clip(RoundedCornerShape(12.dp)).background(C.surface2)
            .border(1.dp, C.line, RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
}

/** Tlačítko, které provede akci až po podržení (ochrana proti náhodnému dotyku). */
@Composable
fun HoldButton(text: String, holdMs: Int = 2000, onDone: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(pressed) {
        if (pressed) {
            progress.animateTo(1f, androidx.compose.animation.core.tween(((1f - progress.value) * holdMs).toInt(), easing = androidx.compose.animation.core.LinearEasing))
            if (pressed) { pressed = false; progress.snapTo(0f); onDone() }
        } else {
            progress.animateTo(0f, androidx.compose.animation.core.tween(200))
        }
    }
    Box(
        Modifier.height(48.dp).widthIn(min = 200.dp).clip(RoundedCornerShape(10.dp)).background(C.surface3)
            .border(1.dp, C.bt, RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    waitForUpOrCancellation()
                    pressed = false
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.value).background(C.bt.copy(alpha = 0.55f)))
        Text(text, color = C.text, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp))
    }
}
