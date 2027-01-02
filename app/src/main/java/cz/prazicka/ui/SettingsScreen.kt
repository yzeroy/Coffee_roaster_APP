package cz.prazicka.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.prazicka.AppViewModel
import cz.prazicka.BuildConfig
import cz.prazicka.data.Backup
import cz.prazicka.net.LinkState
import cz.prazicka.protocol.Proto
import cz.prazicka.variant.Variant
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(vm: AppViewModel, go: (Screen) -> Unit) {
    val settings by vm.settings.collectAsState()
    val update by vm.update.collectAsState()
    val link by vm.link.collectAsState()
    val heating by vm.heating.collectAsState()
    val ctrlCfg by vm.ctrlCfg.collectAsState()
    val recipes by vm.recipes.collectAsState()
    val records by vm.records.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var host by remember { mutableStateOf(settings.host) }
    var port by remember { mutableStateOf(settings.port.toString()) }
    var token by remember { mutableStateOf("") }
    var useSim by remember { mutableStateOf(settings.useSimulator) }
    var searching by remember { mutableStateOf(false) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val parsed = readText(context, uri)?.let { Backup.parse(it) }
            if (parsed == null) vm.toast("Soubor nejde načíst") else vm.importData(parsed.first, parsed.second)
        }
    }

    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Nastavení", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1.4f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel(Modifier.fillMaxWidth()) {
                    SectionTitle("Nástroje")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ToolButton("Kalibrace PID", "konstanty, automatické ladění s prohřátím", Modifier.weight(1f)) { go(Screen.Pid) }
                        ToolButton("Diagnostika", "firmware, log událostí, spojení", Modifier.weight(1f)) { go(Screen.Diag) }
                    }
                }
                Panel(Modifier.fillMaxWidth()) {
                    Row {
                        SectionTitle("Aktualizace aplikace")
                        Spacer1()
                        Label(if (settings.lastUpdateCheck > 0) "Poslední kontrola ${fmtTime(settings.lastUpdateCheck)}" else "Zatím nekontrolováno")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ValueBox("Nainstalováno", BuildConfig.VERSION_NAME, Modifier.weight(1f), size = 17.sp)
                        ValueBox("Varianta", if (BuildConfig.IS_TEST) "Testovací" else "Provozní", Modifier.weight(1f), size = 17.sp)
                        ValueBox("Kanál", if (BuildConfig.IS_TEST) "Testovací vydání" else "Stabilní vydání", Modifier.weight(1f), size = 17.sp)
                    }
                    val latest = update.latest
                    if (latest != null) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.okPanelBg)
                                .border(1.dp, C.ok, RoundedCornerShape(10.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("K dispozici ${latest.tag}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            if (latest.notes.isNotBlank()) Text(latest.notes.take(400), color = C.okText, fontSize = 13.sp)
                            val p = update.progress
                            if (p != null) {
                                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = C.ok, trackColor = C.surface3)
                            } else {
                                PrimaryButton(
                                    if (heating) "Během ohřevu nelze instalovat" else "Stáhnout a nainstalovat (${latest.apkSize / 1024 / 1024} MB)",
                                    { vm.downloadAndInstall() }, enabled = !heating,
                                )
                            }
                        }
                    } else if (update.upToDate) {
                        Text("Aplikace je aktuální.", color = C.okText)
                    }
                    update.error?.let { Text("Kontrola selhala: $it", color = C.dangerText, fontSize = 13.sp) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SecondaryButton(if (update.checking) "Kontroluji…" else "Zkontrolovat teď", { vm.checkUpdate() }, enabled = !update.checking)
                        CheckRow("Kontrolovat při spuštění aplikace", settings.checkUpdatesOnStart) { v -> vm.updateSettings { it.copy(checkUpdatesOnStart = v) } }
                    }
                    Label("Stahuje se z GitHub Releases (${BuildConfig.GITHUB_REPO}). Android instalaci vždy nechá potvrdit. Během ohřevu se aktualizace neinstaluje. Receptury a záznamy zůstanou zachované.")
                    Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
                    // přepínání variant (spec 8b): dvě samostatné aplikace vedle sebe
                    val other = if (BuildConfig.IS_TEST) "provozní (větev main)" else "testovací (větev test)"
                    Text("Varianta aplikace", fontWeight = FontWeight.SemiBold)
                    Label("Provozní a testovací jsou dvě samostatné aplikace vedle sebe, každá má svá data. Přepnutí stáhne poslední vydání druhé větve a nabídne instalaci. Data přeneseš zálohou (Záloha níže → v druhé aplikaci Obnovit), token zadáš znovu.")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SecondaryButton(
                            if (heating) "Během ohřevu nelze" else "Nainstalovat $other",
                            { vm.switchVariant() }, Modifier.weight(1f), enabled = !heating && update.progress == null,
                        )
                        if (vm.otherVariantInstalled()) SecondaryButton("Otevřít $other", { vm.openOtherVariant() }, Modifier.weight(1f))
                    }
                    update.progress?.let { p -> if (update.latest == null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = C.ok, trackColor = C.surface3) }
                }

                // řízení teploty – uloženo v Portentě, platí i bez tabletu (API 8.4a)
                Panel(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("Řízení teploty (automat, strop)")
                        Spacer1()
                        val cfg = ctrlCfg
                        if (cfg != null) Label(if (cfg.saved) "uloženo v Portentě ✓" else "ukládám do Portenty…", color = if (cfg.saved) C.okText else C.warnText)
                    }
                    val cfg = ctrlCfg
                    if (cfg == null || !vm.canOnOff) {
                        Label(if (link is LinkState.Connected) "Firmware zatím neumí bang-bang ani měkký strop (chybí funkce onoff / ceiling)." else "Nastavení je uložené v Portentě – připoj se k ní.")
                    } else {
                        Segmented(
                            listOf("pid" to "PID (plynule)", "onoff" to "Bang-bang (zap / vyp)"),
                            cfg.algo, { v -> vm.setCtrlCfg(algo = v) }, Modifier.fillMaxWidth(),
                        )
                        NumStepper("Plyn zapnuto (bang-bang)", cfg.onoffGas.toInt(), "%", 10, 100, 5) { v -> vm.setCtrlCfg(onoffGas = v.toDouble()) }
                        NumStepper("Plyn vypnuto (bang-bang i strop)", cfg.offGas.toInt(), "%", 0, 90, 5) { v -> vm.setCtrlCfg(offGas = v.toDouble()) }
                        HystStepper(cfg.hyst) { v -> vm.setCtrlCfg(hyst = v) }
                        Label("Vypnuto = plyn na nastavenou hodnotu, modul hořáku zůstává zapnutý (výchozí 10 %, nulu až po ověření na pražičce). Hystereze: o kolik musí teplota klesnout pod cíl nebo strop, než se plyn vrátí – platí pro bang-bang i strop. Portenta ukládá nejvýš 1× za 10 s, aplikace případně chvíli počká.")
                    }
                }

                Panel(Modifier.fillMaxWidth()) {
                    SectionTitle("Připojení k Portentě")
                    if (Variant.hasSimulator) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Vestavěný simulátor Portenty", fontWeight = FontWeight.SemiBold)
                                Label("Jen testovací varianta. Aplikace jde zkoušet bez desky – simulátor mluví stejným API jako firmware.")
                            }
                            Switch(useSim, { useSim = it }, colors = SwitchDefaults.colors(checkedTrackColor = C.warn))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Field(host, { host = it }, "Adresa Portenty", Modifier.weight(1f), mono = true, enabled = !useSim)
                        Field(port, { port = it }, "Port", Modifier.width(100.dp), numeric = true, mono = true, enabled = !useSim)
                        SecondaryButton(if (searching) "Hledám…" else "Najít Portentu", {
                            searching = true
                            scope.launch {
                                val r = vm.discover()
                                searching = false
                                if (r == null) vm.toast("Portenta v síti nenalezena – zadej adresu ručně")
                                else { host = r.host; port = r.port.toString(); vm.toast("Nalezeno: ${r.host} (firmware ${r.fw ?: "?"})") }
                            }
                        }, enabled = !useSim && !searching)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Field(
                            token, { token = it.filter { c -> c.code in 0x21..0x7E }.take(32) },
                            if (vm.hasToken()) "Token (uložen – vyplň jen pro změnu)" else "Token (8–32 znaků bez mezer)",
                            Modifier.weight(1f), password = true,
                        )
                        PrimaryButton("Uložit a připojit", {
                            vm.saveConnection(host, port.toIntOrNull() ?: Proto.PORT, token.ifEmpty { null }, useSim)
                            token = ""
                        })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val (txt, col) = when (val l = link) {
                            is LinkState.Connected -> (if (l.simulator) "Spojeno se simulátorem" else "Spojeno · firmware ${l.hello.fw ?: "?"} · protokol ${l.hello.proto ?: "?"}") to C.ok
                            is LinkState.Connecting -> "Připojuji k ${l.target}…" to C.warn
                            is LinkState.Failed -> l.reason to C.danger
                            LinkState.Replaced -> "Spojení převzalo jiné zařízení" to C.warn
                            LinkState.Idle -> "Vyplň adresu a token" to C.faint
                        }
                        Dot(col)
                        Text(txt, fontSize = 13.sp)
                    }
                    Label("Token se ukládá šifrovaně v tabletu a nikdy se nezobrazuje.")
                }
            }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel(Modifier.fillMaxWidth()) {
                    SectionTitle("Vzhled")
                    Label("Motiv", size = 13.sp)
                    Segmented(
                        listOf("dark" to "Tmavý", "light" to "Světlý", "system" to "Podle systému"), settings.theme,
                        { v -> vm.updateSettings { it.copy(theme = v) } }, Modifier.fillMaxWidth(),
                    )
                    Label("Velikost rozhraní", size = 13.sp)
                    Segmented(
                        listOf(90, 100, 110, 120).map { it.toString() to "$it %" }, settings.uiScale.toString(),
                        { v -> vm.updateSettings { it.copy(uiScale = v.toInt()) } }, Modifier.fillMaxWidth(),
                    )
                    Label("Spodní okraj (pás pod aplikací)", size = 13.sp)
                    Segmented(
                        listOf(0, 16, 32, 48).map { it.toString() to if (it == 0) "žádný" else "$it dp" }, settings.bottomBand.toString(),
                        { v -> vm.updateSettings { it.copy(bottomBand = v.toInt()) } }, Modifier.fillMaxWidth(),
                    )
                    Label("Rozvržení se přizpůsobí obrazovce samo, velikostí a okrajem jde doladit.")
                }
                Panel(Modifier.fillMaxWidth()) {
                    SectionTitle("Pražení a výzvy")
                    CheckRow("Zvuk výzvy ke vsypání a vysypání", settings.soundPrompts) { v -> vm.updateSettings { it.copy(soundPrompts = v) } }
                    CheckRow("Zvuk při ztrátě spojení", settings.soundLink) { v -> vm.updateSettings { it.copy(soundLink = v) } }
                    CheckRow("Zaznamenávat ruční pražení (výchozí odpověď v dialogu)", settings.recordManual) { v -> vm.updateSettings { it.copy(recordManual = v) } }
                    Label("Chlazení po vysypání (spustí se vysypáním, vypínáš ho sám)", size = 13.sp)
                    Label("Míchač")
                    Segmented(listOf(30, 60, 80, 100).map { it.toString() to "$it %" }, settings.manualCooler.toString(), { v -> vm.updateSettings { it.copy(manualCooler = v.toInt()) } }, Modifier.fillMaxWidth())
                    Label("Chlazení (chladicí ventilátor)")
                    Segmented(listOf(50, 80, 100).map { it.toString() to "$it %" }, settings.manualCoolfan.toString(), { v -> vm.updateSettings { it.copy(manualCoolfan = v.toInt()) } }, Modifier.fillMaxWidth())
                    Label("Tlačítka událostí při pražení (Vsypání, Vysypání, Poznámka a Smazat značku jsou vždy)", size = 13.sp)
                    listOf(
                        "tp" to "Obrat", "maillard" to "Maillard", "maillard_end" to "Konec Maillarda",
                        "fc_start" to "1. crack (bez něj se nepočítá vývoj / DTR)", "fc_end" to "Konec 1. cracku", "sc_start" to "2. crack",
                    ).forEach { (k, label) ->
                        CheckRow(label, k !in settings.hiddenEvents) { v ->
                            vm.updateSettings { it.copy(hiddenEvents = if (v) it.hiddenEvents - k else it.hiddenEvents + k) }
                        }
                    }
                    Label("Buben a odtah při zapálení (Zapálit i Spustit pražení)", size = 13.sp)
                    NumStepper("Buben", settings.igniteDrumPct, "%", 10, 100, 5) { v -> vm.updateSettings { it.copy(igniteDrumPct = v) } }
                    NumStepper("Odtah", settings.igniteExhaustPct, "%", 10, 100, 5) { v -> vm.updateSettings { it.copy(igniteExhaustPct = v) } }
                    Label("Plyn po vsypání (od vsypání se praží ručně)", size = 13.sp)
                    Segmented(
                        listOf("pid" to "Jako automat před vsypáním", "fixed" to "Pevná hodnota"),
                        settings.gasAfterCharge, { v -> vm.updateSettings { it.copy(gasAfterCharge = v) } }, Modifier.fillMaxWidth(),
                    )
                    if (settings.gasAfterCharge == "fixed") {
                        NumStepper("Plyn po vsypání", settings.gasAfterChargePct, "%", 10, 100, 5) { v -> vm.updateSettings { it.copy(gasAfterChargePct = v) } }
                    }
                    Label("Obrazovka během ohřevu nezhasíná.")
                }
                Panel(Modifier.fillMaxWidth()) {
                    SectionTitle("Graf – zobrazené křivky")
                    Curves.all.forEach { (key, label) ->
                        CheckRow(label, key !in settings.hiddenCurves) { v ->
                            vm.updateSettings { it.copy(hiddenCurves = if (v) it.hiddenCurves - key else it.hiddenCurves + key) }
                        }
                    }
                }
                Panel(Modifier.fillMaxWidth()) {
                    SectionTitle("Data")
                    Label("${recipes.size} receptur · ${records.size} záznamů")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Zálohovat vše", {
                            shareFile(context, "prazicka-zaloha-${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())}.json", "application/json", Backup.export(recipes, records))
                        }, Modifier.weight(1f))
                        SecondaryButton("Obnovit ze zálohy", { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }, Modifier.weight(1f))
                    }
                }
                Panel(Modifier.fillMaxWidth()) {
                    SectionTitle("O aplikaci")
                    KeyValue("Aplikace", "${if (BuildConfig.IS_TEST) "Pražička TEST" else "Pražička"} ${BuildConfig.VERSION_NAME}")
                    KeyValue("Protokol", "${Proto.VERSION} (API 1.8)")
                    KeyValue("Zdroj", "github.com/${BuildConfig.GITHUB_REPO}")
                }
            }
        }
    }
}

@Composable
private fun ToolButton(title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(10.dp)).background(C.surface2)
            .border(1.dp, C.line, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(sub, color = C.muted, fontSize = 12.sp)
        }
        Text("›", color = C.muted, fontSize = 22.sp)
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange, colors = CheckboxDefaults.colors(checkedColor = C.bt, checkmarkColor = C.bg, uncheckedColor = C.muted))
        Text(label, fontSize = 14.sp)
    }
}

private fun fmtTime(ms: Long) = SimpleDateFormat("d. M. HH:mm", Locale.US).format(Date(ms))

/** Řádek s číslem a tlačítky − / + po [step]. */
@Composable
private fun NumStepper(label: String, value: Int, unit: String, min: Int, max: Int, step: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        SecondaryButton("−$step", { onChange((value - step).coerceIn(min, max)) }, height = 36.dp)
        Text("$value $unit", fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.width(64.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        SecondaryButton("+$step", { onChange((value + step).coerceIn(min, max)) }, height = 36.dp)
    }
}

/** Hystereze po 0,5 °C (0,5–20 °C). */
@Composable
private fun HystStepper(value: Double, onChange: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Hystereze", fontSize = 13.sp, modifier = Modifier.weight(1f))
        SecondaryButton("−0,5", { onChange((value - 0.5).coerceIn(0.5, 20.0)) }, height = 36.dp)
        Text(String.format(java.util.Locale("cs"), "%.1f °C", value), fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.width(72.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        SecondaryButton("+0,5", { onChange((value + 0.5).coerceIn(0.5, 20.0)) }, height = 36.dp)
    }
}
