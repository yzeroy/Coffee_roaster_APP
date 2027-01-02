# Specifikace aplikace – Pražička (Android tablet)

Verze: návrh 1, 26. 11. 2026

Aplikace nahrazuje Artisan a sériovou konzoli Portenty. Zobrazuje průběh pražení, ovládá pražičku přes Portentu, ladí PID a spravuje knihovnu receptur a záznamy pražení.

## 1. Zdroje pravdy

| Dokument | Kde | Co určuje |
|---|---|---|
| API (`API.md`) | repozitář firmwaru (hlavní kopie) a projekt „Prazicka“ v claude.ai | **jediné závazné rozhraní** s Portentou: zprávy, příkazy, povolené stavy, chyby |
| Stav projektu (`prazicka_stav_projektu.md`) | projekt „Prazicka“ | stavový automat, bezpečnostní pravidla, hardware |
| tato specifikace | `docs/` v tomto repozitáři | co aplikace dělá a jak vypadá |

Když se tato specifikace a API rozcházejí, platí API. Změna rozhraní = nejdřív změna `API.md` (řeší se v chatu firmwaru nebo společně), teprve potom aplikace.

## 2. Základní zásady

1. **Portenta rozhoduje, aplikace žádá.** Aplikace nikdy nepředpokládá, že příkaz proběhl – čeká na `ack` a skutečný stav bere jen ze zprávy `status`.
2. **Neplatná hodnota není nula.** `null` se zobrazuje jako „—“ a v grafu jako mezera, nikdy jako 0.
3. **Odmítnutí je vidět.** Každý `ack` s `ok:false` se ukáže obsluze srozumitelně (kód `err` přeložený do češtiny + `msg`). Varování (`event` s `level:"warn"`) se ukazují nevtíravě, chyby výrazně.
4. **Příkaz bez odpovědi** do 2 s se označí jako nepotvrzený a aplikace ho sama neopakuje (kromě `ping`).
5. **Kritické akce vyžadují potvrzení** dialogem nebo podržením tlačítka: `heat_start`, `recipe_start`, `restart`, uložení PID (`save:true`), `roast_event drop`. `heat_stop` naopak musí být vždy na jeden dotek: červené tlačítko **STOP pražení** dole v levé liště, viditelné na každé obrazovce a nezakryté žádným dialogem ani varováním. Vypne hořák a přeruší běžící recepturu (zůstane nahraná). Nejde o nouzové zastavení – to je hardwarové tlačítko STOP na pražičce, aplikace to nesmí naznačovat.
6. **Token** pro přihlášení k Portentě se zadává jen v nastavení aplikace a ukládá šifrovaně v zařízení. Nikdy není v kódu ani v repozitáři.
7. Rozhraní je **česky**, s diakritikou (texty z Portenty přicházejí bez diakritiky a zobrazují se tak, jak přišly).

## 3. Zařízení

- Android tablet, orientace na šířku. Návrh i pro menší tablety (cca 8″), ovládací prvky dost velké na dotyk v pracovním prostředí.
- Obrazovka během pražení nezhasíná.
- Motiv **Tmavý / Světlý / Podle systému** (Nastavení), výchozí tmavý (lépe čitelný graf). Světlý motiv je na jasné místo u pražičky; barvy křivek se volí tak, aby byly čitelné v obou.
- **Rozvržení se přizpůsobí obrazovce samo** (konkrétní tablet zatím není znám):
  - žádné pevné šířky panelů – graf zabere zbytek místa, panel hodnot a karty ovládání mají jen minimální a maximální šířku,
  - podle dostupné šířky (v dp) aplikace volí rozvržení: **široké** (≥ 1200 dp: graf + panel hodnot vpravo + spodní řada karet), **střední** (840–1199 dp: užší panel hodnot, karty měničů a plamene vedle sebe se zalamováním), **kompaktní** (< 840 dp: panel hodnot jako pruh nad grafem, ovládání ve spodní části s posouváním),
  - nic nesmí přesahovat okraj obrazovky; když se obsah nevejde, část se posouvá, nikdy se neořízne,
  - tlačítka zůstávají aspoň 48 dp vysoká (dotyk v rukavici),
  - **Velikost rozhraní** v Nastavení: 90 / 100 / 110 / 120 % – zvětší nebo zmenší všechna písma a prvky najednou, pro jemné doladění na konkrétním tabletu.
  - aplikace se odsadí od systémových lišt Androidu (stavová a navigační lišta) a dole má **pás** (Nastavení → Spodní okraj: žádný / 16 / 32 / 48 dp, výchozí 16), aby ovládání nebylo až u hrany displeje,

## 4. Obrazovky

### 4.0 Selftest a upozornění

**Dialog „Probíhá selftest“** se ukáže, když Portenta startuje (BOOT → PREFLIGHT → STOP_CONFIRM → READY), po restartu z chyby a při prvním připojení aplikace (a vždy, když se Portenta mezitím restartovala – jiný `boot_id`):
- řádky **Tlačítko STOP**, **Napájení PSU**, **Teploty** (zrno, vzduch, komín čtou platné hodnoty), **Měniče** (každý zvlášť: rozjezd na kontrolní rychlost a zastavení), vedle každého ✓ / ✗ (během kontroly kolečko),
- aplikace nic nespouští, jen sleduje `status`; rozhoduje Portenta (při chybě přejde do `HALTED`, dialog ukáže, co selhalo),
- **měniče** jsou ✓, když Portenta po kontrole (`PREFLIGHT` → `STOP_CONFIRM` → `READY`) pokračuje bez chyby; ✗ jen při chybě 10 (nerozjel se) nebo 14 (nezastavil) s označeným měničem. Aplikace nesmí rozhodovat podle toho, jestli sama zachytila rozjetý měnič – `status` chodí jen 2× za sekundu a kontrolní rozjezd je krátký,
- po skončení musí obsluha kliknout **OK**; během kontroly je OK neaktivní,
- připojí-li se aplikace k Portentě, která už je připravená, otáčení měničů se neopakuje – kontroluje se jen, že vstupy, teploty a měniče odpovídají,
- za ohřevu (návrat po výpadku WiFi) se dialog neukazuje.

**Blikání celé obrazovky:** u výzev, které vyžadují obsluhu u pražičky (předehřev hotový – nasyp zrno, připraveno k vysypání), **bliká celá obrazovka poloprůhlednou zelenou** (zhruba 1× za sekundu, střídavě silný zelený závoj a nic). Okno výzvy je **nad** závojem a nebliká, aby šlo číst. Tlačítko STOP pražení v liště zůstává vidět a funguje; závoj dotyky nepřebírá. Bliká, dokud obsluha nepotvrdí akci (Vsypáno / Vysypáno) – zavření okna blikání nevypne.

Levá lišta: **Pražení, Receptury, Záznamy, Nastavení** (v testovací variantě navíc **Test**) a dole červené **STOP pražení**. Kalibrace PID a Diagnostika jsou v Nastavení. Receptury jdou ve verzi 0.2 upravovat, ale ne spustit (bod 4.2).

### 4.1 Pražení (hlavní obrazovka) – verze 0.2: ruční ovládání

**Rozsah verze 0.2 (rozhodnutí obsluhy 30. 12. 2026):** pražička se ovládá **ručně táhly a tlačítky**, podobně jako v Artisanu, a pražení se zaznamenává. Jediná automatická část je **předehřev** (PID drží teplotu, aplikace odpočítává výdrž). **Od vsypání je vše ručně** – aplikace nic neřídí a nic sama nezapisuje. Řízení teploty během pražení je připravené v kódu, ale skryté do dalších verzí (bod 9a). Receptury jdou upravovat, ale ne spustit (bod 4.2). Kalibrace PID zůstává v Nastavení (PID se používá pro předehřev).

Obrazovka má tři části: graf, panel hodnot se záhlavím a ovládání (táhla a tlačítka událostí).

**Graf (většina plochy)**
- Osa X: čas od vsypání (před vsypáním záporný čas nebo čas od začátku záznamu).
- Křivky: teplota zrna `bt`, odtah – komín `exh` (TP2), vzduch – okolí `air` (TP1, ve výchozím stavu skrytá), RoR zrna `bt_ror` (počítá Portenta, vlastní osa vpravo), **RoR odtahu** (čárkovaně, počítá aplikace z `exh` jako sklon přímky proložené vzorky za posledních 30 s, °C/min), plyn (vlastní osa 0–100 %).
- **Předpověď teploty zrna**: čárkovaná úsečka z aktuálního bodu 60 s dopředu podle současného RoR zrna, zakončená tečkou, lehce před aktuální teplotou. Jen zobrazení, neukládá se a nic neřídí.
- Cílová teplota se kreslí jen během předehřevu. Křivka receptury se ve verzi 0.2 nekreslí (receptura nejde spustit).
- **Svislé značky** zapisuje **jen obsluha tlačítky** (žádná značka se nezapisuje automaticky): Vsypání, Obrat, Maillard, Konec Maillarda, 1. crack, Konec 1. cracku, 2. crack, Vysypání, Poznámka. Dále značky předehřevu (níže) a chyby.
- **Doba úseků**: mezi každými dvěma sousedními značkami událostí (od Vsypání do Vysypání) je v grafu vypsaná délka úseku, např. „Obrat → Maillard 2:35“. Pásmo mezi Maillard a Konec Maillarda je podbarvené.
- **Posun značky**: klepnutí na svislou značku otevře okno s posunem o −60 / −30 / −10 / +10 / +30 / +60 s. Posun se hned projeví v grafu, v délkách úseků, ve stopkách a v ukládaném záznamu. Portentě se nic neposílá.
- **Předehřev je v grafu vždy zapsaný**: značka **Předehřev** při spuštění, **Teplota dosažena** (začátek výdrže), **Předehřev hotov** a podbarvené pásmo výdrže. Značky se ukládají i do záznamu.
- Viditelnost křivek lze zapínat a vypínat.
- **Přiblížení** (na obrazovce Pražení i v Záznamech): dva prsty přiblíží čas i teploty kolem místa mezi prsty, tažením se výřez posouvá. Mřížka a popisky os se přizpůsobí (při přiblížení i po sekundách a po 5 °C). Dvojí klepnutí nebo tlačítko **„Celý průběh“** vrátí celý graf. Klepnutí na značku dál otevírá její posun. Po vsypání (nová osa času) se přiblížení zruší.
- Bez záznamu ukazuje graf během pražení jen probíhající ohřev (od zapálení) – stejně jako záznam, takže zapnutí záznamu během pražení graf nezmění.
- **Reset grafu**: smaže dosavadní průběh a začne čas znovu od 0. S potvrzením. Když běží záznam, dosavadní část se ze záznamu odstraní. Na řízení pražičky nemá vliv.

**Panel hodnot a záhlaví**
- Čísla na panelu jsou vždy na jednom řádku: když se nevejdou (např. 210,3 °C vedle okénka s cílem / stropem), písmo se samo zmenší.
- Velké číslo: teplota zrna a RoR zrna. Menší: odtah (komín), RoR odtahu, vzduch (okolí), plyn.
- Stav automatu česky (např. „Připraveno“, „Zapalování“, „Předehřev“, „Pražení“, „Chyba“).
- V záhlaví vedle názvu:
  - **celkový čas pražení** od Vsypání,
  - **stopky** – běží od Vsypání a **vynuluje je každá událost** (Obrat, Maillard, Konec Maillarda, 1. crack, Konec 1. cracku, 2. crack, Vysypání); u stopek je napsané, od které události běží. Poznámka stopky nenuluje.
  - Během předehřevu stopky ani celkový čas neběží. Při Vysypání se oboje zastaví.
  - **Vývoj (DTR)** – po 1. cracku: „vývoj m:ss“ a procento = (čas od začátku 1. cracku) ÷ (čas od vsypání) × 100 %. Během pražení se počítá do aktuálního času, při vysypání se zastaví na konečné hodnotě (ta je i v detailu záznamu). Posun značek ho přepočítá.
- Indikátory vpravo nahoře: spojení, **STOP OK**, **PSU OK**, **PLAMEN OK / NOK / VYP** (`burner.flame`), simulace (když firmware hlásí `sim_vfd`/`sim_temp`).
- Je-li plyn vypnutý za pražení (níže), záhlaví ukáže „Plyn vypnutý – pražení běží dál“.

**Zapálit (standby, bez pražení)** – v klidu tlačítko **Zapálit**: aplikace rozjede buben a odtah na rychlosti z Nastavení („Buben a odtah při zapálení“, výchozí 80 %), počká, až se roztočí, a pošle `heat_start` bez cíle (API 15.5). Hořák hoří, plyn řídíš táhlem, nic se nezaznamenává, stopky neběží. Pak **Spustit pražení** (automat převezme předehřev bez nového zapalování: `sp_set` + `mode_set pid`, graf začne od 0, podle volby záznam), nebo **Vypnout hořák**.

**Spuštění pražení (dialog) – předehřev jako dosud**
- teplota předehřevu (předvyplněná poslední použitá),
- **výdrž** (min, 0 = bez výdrže; předvyplněná poslední použitá): PID dojede na teplotu a drží ji po zadanou dobu, odpočet běží od prvního dosažení teploty ±3 °C a počítá ho aplikace,
- **„Zaznamenat toto pražení?“ Ano / Ne** – výchozí volba podle Nastavení,
- **Spustit** rozjede buben a odtah na rychlosti z Nastavení a pošle `heat_start` se `sp` (API 8.2): zapálení, `RUNNING`, Portenta drží teplotu v režimu `pid`. Za hoření (po Zapálit) bez nového zapalování.
- **Zpět na automat**: když během předehřevu (před vsypáním) pohneš táhlem plynu, Portenta přejde na ruční plyn; tlačítko „Zpět na automat předehřevu“ vrátí řízení automatu (`sp_set` + `mode_set pid`). Po vsypání už ne.
- Během předehřevu velký odpočet „Předehřev – zbývá mm:ss“, před dosažením teploty „Předehřev – ohřev na X °C“. Po konci výdrže výzva **„Předehřev hotový – vsyp zrno“** se zvukem a zeleným blikáním celé obrazovky (bod 4.0). Před koncem výdrže jde vsypat i tak, s upozorněním.
- Pokud firmware neumí PID (`pid` chybí v `caps`), dialog teplotu nenabízí a předehřev se řídí táhlem plynu.

**Vsypání = konec předehřevu, dál vše ručně**
- Tlačítko **Vsypání** zapíše značku a přepne pražení do úplně ručního režimu: aplikace pošle `gas_set` s počátečním plynem pro ruční pražení. Portenta tím okamžitě přejde do `manual` přesně na zadanou hodnotu, bez dalšího kroku PID (API 15.5). Aplikace převzetí ověří podle `status` (`ctrl.mode = manual`, `burner.gas`), ne podle `ack`. Od té chvíle aplikace neposílá `mode_set` ani `sp_set` a nic nereguluje.
- **Počáteční plyn po vsypání** je nastavitelný (Nastavení, bod 4.6): výchozí „jako automat těsně před vsypáním“ (poslední `ctrl.out`), druhá možnost „pevná hodnota X %“. Logika i hodnota jsou v kódu na jednom místě – mohou se v dalších verzích změnit.

**Ovládání – táhla (hlavní ovládací prvky)**
- Tři **vodorovná táhla pod sebou**: **Plyn, Buben, Odtah**. Krok **5 %**, u každého tlačítka **−** a **+** (po 5 %) a velká hodnota v %. U bubnu a odtahu i skutečná rychlost (a otáčky bubnu). Při tažení se hodnota posílá nejvýš 2× za sekundu a vždy poslední hodnota po puštění (API 3.2).
- **Plyn**: 10–100 %. S firmwarem, který umí `gas_off` (API 15.2, čeká na schválení), **0–100 %**: 0 vypne hořák, pražení běží dál (čas, stopky, záznam, buben a odtah); posunutí na 10 % a víc hořák znovu zapálí (Portenta, studené zapálení). Pražení končí jen Vysypáním nebo STOP pražení.
- Během předehřevu táhlo plynu ukazuje výstup automatu; posunutí převezme plyn ručně (jako dosud), odpočet výdrže běží dál.
- **Buben a Odtah**: za ohřevu 10–100 % (nesmí stát, API 8.1), mimo ohřev i STOP.
- **Míchač a Chlazení** (chladicí ventilátor): menší ovládání (dlaždice, klepnutím okno s táhlem, krok 5 %, a STOP). Oba jsou **samostatné** a mohou běžet každý zvlášť. Jediná vazba: **spuštění míchače spustí i chlazení** na 100 %, pokud chlazení stojí. Vypnutí chlazení míchač nezastaví. Vazbu hlídá **Portenta** (API 15.4, funkce `cool_link`); aplikace navíc sama pošle zapnutí chlazení před míchačem, aby vazba platila i se starším firmwarem.
- Názvy měničů: 0 **Buben**, 1 **Odtah**, 2 **Míchač**, 3 **Chlazení**.

**Ovládání – tlačítka událostí**
- Řada tlačítek: **Vsypání, Obrat, Maillard, Konec Maillarda, 1. crack, Konec 1. cracku, 2. crack, Vysypání, Konec chlazení, Poznámka**.
- 2. crack jde v Nastavení skrýt (když se 2. crack nepraží).
- Každá událost jde zapsat jednou; omylem zapsanou jde posunout (výše) nebo smazat. Značky si vede jen aplikace, Portentě se neposílají (bez receptury o nich neví, API 8.6.4).

**Vysypáním vše končí** (rozhodnutí obsluhy 31. 12. 2026, API 1.16)
- **Vysypání** (po potvrzení): aplikace pošle `heat_stop` (hořák off), pražení končí a **záznam se hned uloží**; graf končí vysypáním. Stopky a celkový čas se zastaví.
- Chlazení **není součástí pražení**: vysypání jen spustí Chlazení a Míchač na rychlosti z Nastavení, běží, dokud je obsluha nevypne na kartě Chlazení. Buben a odtah běží dál. Do záznamu ani grafu se chlazení nezapisuje.
- Aplikace je hned připravená na další pražení (Zapálit / Spustit pražení).
- Při výpadku spojení Portenta po 15 s zastaví všechny měniče včetně chlazení (API bod 5, rozhodnutí obsluhy: zatím beze změny).
- Opakované zapálení (`reignite`), když plamen zhasne za provozu. Během opakovaného zapálení zůstává `burner.flame` = 1 (API 8.2), aplikace ukazuje „ZAPALOVÁNÍ“.

**Zaseknutý buben** (API 15.3, chyba 15, čeká na schválení): Portenta vypne plyn, zastaví buben, odtah dá na 20 %, Chlazení na 100 % a Míchač zastaví. Aplikace zobrazí chybu „Buben se zasekl“ s popisem, co Portenta udělala.

**Chybový stav (HALTED)**
- Celoobrazovkový pruh s kódem a příčinou česky (tabulka kódů z API, neznámý kód = „neznámá chyba (kód N)“), měnič, kterého se chyba týká, čas vzniku chyby a popis z Portenty (`fault.msg`).
- Tlačítko `Restart` (jen když STOP i PSU jsou v pořádku, jinak vysvětlení, co je potřeba).
- Po restartu aplikace upozorní, že ohřev je blokovaný, dokud ho obsluha nezruší (`heat_blocked`).

### 4.2 Receptury

**Ve verzi 0.2 viditelné a funkční, ale nejdou spustit.** Knihovna, editor, kontrola receptury, import a export i „Vytvořit recepturu ze záznamu“ fungují. Tlačítko spuštění receptury není (na obrazovce Pražení ani v knihovně), místo něj krátký text „Spuštění receptur přijde v další verzi“. Aplikace Portentě neposílá `recipe_load` ani `recipe_start` (API 15.5).

- Knihovna: seznam, hledání, duplikace, smazání, import/export souboru.
- Editor:
  - název, `charge_bt`, **předehřev – výdrž** (`preheat_s`, API 1.7), `charge_gas`, `pid_delay_s`,
  - křivka teploty zrna – tabulka bodů i úprava tažením bodů v grafu,
  - rozpis měničů po časech (tabulka),
  - podmínka vysypání (`drop.bt`, `drop.t_max`). Chlazení není součástí receptury (API 1.16) – vysypáním receptura končí.
- Aplikace recepturu zkontroluje **stejnými pravidly jako firmware** (rozsahy, počty bodů, rostoucí časy, buben a odtah min. 10 %) ještě před odesláním; konečné slovo má Portenta (`bad_recipe`).
- „Vytvořit recepturu ze záznamu“: z uloženého pražení se nabídne křivka `bt` a rozpis měničů jako výchozí návrh.
- Nahrání do Portenty (`recipe_load`) a start (`recipe_start`) z hlavní obrazovky nebo z knihovny.

### 4.3 Kalibrace PID

Není v levé liště, otevírá se z **Nastavení → Kalibrace PID** (používá se zřídka). Tlačítko STOP pražení v liště zůstává viditelné i tady.

- Zobrazení aktuálních konstant (`pid_get`) a příznaku „uloženo trvale“.
- **Panel hodnot čísly** (nejen v grafu): teplota zrna (velké číslo), cíl, plyn, RoR, stav hořáku/plamene; během ladění fáze, cyklus x z y, uplynulý čas a **zbývající čas fáze** (`phase_left_s`).
- Živý graf `bt`, `sp`, `out` s **pevnou časovou osou** od začátku ladění (nebo od otevření obrazovky); osa se rozšiřuje, neposouvá se s každým vzorkem.
- Ruční ladění: pole `kp`, `ki`, `kd`, tlačítka „Vyzkoušet“ (`save:false`) a „Uložit trvale“ (`save:true`, s potvrzením; Portenta přijme uložení nejvýš 1× za 10 s, tlačítko je mezitím neaktivní).
- Automatické ladění (API 1.6, bod 8.5):
  - **Prohřátí bubnu** před laděním: teplota a doba (`soak_sp`, `soak_s`); drží je PID se **současnými** konstantami. Doba se počítá od prvního dosažení teploty prohřátí. Doba 0 = bez prohřátí.
  - Ladění: cíl `sp`, `gas_low`, `gas_high`, `cycles`.
  - **Spustit jde z klidu (`READY`)** – Portenta sama zapálí – i za běžícího ohřevu (`RUNNING`). Ne během receptury.
  - Průběh: zapálení → prohřátí (odpočet) → najetí na cíl → kmity → hotovo; tlačítko „Přerušit“ (`autotune_abort`), STOP pražení funguje vždy.
  - Chybové hlášení Portenty (`autotune_result ok:false`) aplikace ukáže i s radou (např. „max. plyn nestačí na cíl – zvyš gas_high“).
- Výsledek ladění: navržené konstanty vedle současných, možnost upravit a teprve pak použít. Nic se nepoužije automaticky.
- Upozornění před laděním na skutečné pražičce: dokud firmware nemá limity přehřátí (etapa 3), aplikace zobrazí varování.

### 4.4 Záznamy pražení

- Historie: datum, receptura, délka, teplota vysypání, poznámka, hodnocení.
- Detail: graf jako na hlavní obrazovce, tabulka událostí, poznámky (zrno, šarže, hmotnost před/po, úbytek %).
- Porovnání dvou záznamů v jednom grafu.
- Export a import (viz bod 6).

### 4.5 Diagnostika

Není v levé liště, otevírá se z **Nastavení → Diagnostika**.

- Výstup `get_diag`: verze firmwaru, sestavení, doba běhu, důvod posledního startu (`reset_reason` – výrazně upozornit na `watchdog` a `brown_out`), IP, MAC, simulace, počty přihlášení, panik a odmítnutých přihlášení, poslední chyby měničů, PID, konfigurace.
- Log událostí (`event`) s filtrem podle úrovně a kódu, kopírování a export.
- Stav spojení: zpoždění odpovědí, počet výpadků od spuštění.
- Náhrada sériové konzole: všechny funkce, které dnes nabízí konzole (`s`, `ip`, `r`, simulace), jsou dostupné tady nebo na hlavní obrazovce.

### 4.6 Nastavení

- Adresa Portenty a port (výchozí 5020) – tlačítko „Najít Portentu“ (UDP dotaz podle API bod 2.3), jinak ruční zadání IP. Nalezená adresa se uloží.
- Token (8–32 znaků ASCII bez mezer, aplikace kontroluje už při zadání), test spojení.
- **Vzhled:** motiv Tmavý / Světlý / Podle systému, Velikost rozhraní 90–120 % (bod 3).
- Zvuky výzev, jednotky času v grafu, výchozí viditelnost křivek.
- **Kalibrace PID** (bod 4.3) a **Diagnostika** (bod 4.5) – otevírají se odsud.
- „Ukládat ruční pražení“ – výchozí odpověď v dialogu před ručním pražením.
- **Tlačítka událostí při pražení**: zaškrtávátka pro Obrat, Maillard, Konec Maillarda, 1. crack, Konec 1. cracku a 2. crack (výchozí vše zapnuto; dřívější volba „Používat 2. crack“ se převezme). Vsypání, Vysypání, Poznámka a Smazat značku jsou vždy. Skrytá tlačítka se nezobrazí a ostatní se rozloží do uvolněného místa; stopky nulují jen zobrazené události; bez 1. cracku se nepočítá vývoj (DTR). Uložené záznamy se nemění.
- **Plyn po vsypání**: „jako automat těsně před vsypáním“ (výchozí) nebo „pevná hodnota“ (5–100 % po 5 %).
- **Buben a odtah při zapálení** (10–100 % po 5 %, výchozí 80 %) – pro Zapálit i Spustit pražení.
- Chlazení po vysypání: rychlost Míchače a Chlazení.
- Aktualizace aplikace (bod 7).
- O aplikaci: verze aplikace, varianta (provozní / testovací), verze protokolu.

## 5. Spojení

Podle API (body 4 a 5):

- Po spuštění se aplikace připojí, pošle `hello`; při `bad_token` nebo `proto` přestane zkoušet a zobrazí důvod (u `proto`: je potřeba aktualizovat aplikaci nebo firmware).
- `ping` každou 1 s, když se jinak nic neposílá.
- Bez `status` 3 s → spojení považováno za ztracené, nové pokusy každé 2 s.
- **Ztráta spojení za ohřevu** (poslední známý stav `IGNITION_*` nebo `RUNNING`): přes celou obrazovku varování s odpočtem do 15 s od posledního úspěšného spojení – „Portenta za X s vypne hořák a přejde do chyby“. Po obnovení se varování zavře a aplikace ukáže skutečný stav.
- Portenta přijímá jen jednoho klienta. Připojí-li se jiné zařízení, staré spojení se zavře – aplikace pak ukáže „Spojení převzalo jiné zařízení“ a sama se znovu nepřipojuje, dokud to obsluha nepotvrdí (aby se dvě zařízení nepřetahovala).
- Aplikace běží jako služba v popředí během ohřevu, aby ji systém neuspal a spojení nespadlo při zhasnutí obrazovky nebo přepnutí aplikace.

## 6. Záznam pražení

- Záznam začíná `recipe_start` (vždy) nebo `heat_start` (jen když obsluha v dialogu zvolila „Zaznamenat“) a končí `recipe_end`, návratem do klidu po `heat_stop`, nebo chybou.
- Během ručního pražení bez záznamu jde záznam ještě zapnout tlačítkem „Začít zaznamenávat“ (od toho okamžiku).
- Ukládá se každá zpráva `status` (2 Hz) a každý `event`. Výpadky spojení zůstanou v záznamu jako mezery a jsou v grafu vyznačené.
- Ukládání průběžně během pražení (při pádu aplikace se záznam neztratí).
- Formát: vlastní, verzovaný (obsahuje verzi aplikace, firmwaru a protokolu). Export do CSV. **Export do formátu Artisanu (.alog)** – k ověření, zda je proveditelný, užitečný pro porovnání se staršími pražením.
- Záloha: export celé knihovny (receptury + záznamy) do jednoho souboru.

## 7. Aktualizace aplikace

- Vydání přes **GitHub Releases** tohoto repozitáře (podrobně `docs/vetve_a_vydavani.md`).
- Aplikace při spuštění (a z nastavení ručně) zkontroluje nejnovější vydání svého kanálu, nabídne stažení a instalaci.
- Android instalaci aplikace z jiného zdroje než obchodu vždy nechá potvrdit uživatelem (jednorázové povolení „instalovat neznámé aplikace“ + potvrzení každé instalace). Úplně tichá instalace se neplánuje.
- **Za ohřevu se aktualizace nenabízí ani neinstaluje.**
- Postup, jak aktualizaci vyzkoušet, je v `docs/vetve_a_vydavani.md` (Vyzkoušení aktualizace z GitHubu).

## 7a. Aktualizace firmwaru Portenty (plánováno, čeká na API – bod 15.1)

- **Provozní aplikace nese firmware**, se kterým k sobě patří (verze, SHA-256, bez simulace). Hotový soubor dodá chat firmwaru do repozitáře aplikace do složky `firmware/` (soubor + popis), sestavení aplikace ho přibalí do APK.
- Po připojení aplikace porovná verzi v Portentě (`hello_ack.fw`) s přibalenou. Je-li přibalená novější, nabídne „V Portentě je X, s aplikací přišel Y. Nahrát?“. **Nikdy nenahrává bez potvrzení.** Stejná nebo novější verze v Portentě → nic nenabízí; ruční nahrání přibaleného firmwaru zůstává v Diagnostice.
- **Testovací aplikace firmware nenese**, umožňuje ručně nahrát soubor vybraný v tabletu (Diagnostika → Nahrát firmware ze souboru).
- Nahrávat jde jen ve stavu Připraveno (hořák vypnutý, měniče stojí, neběží receptura ani ladění). Průběh v procentech, po přenosu kontrola SHA-256, restart Portenty až po potvrzení, po restartu aplikace ověří novou verzi.
- Provozní aplikace nikdy nenahraje firmware se simulací.
- **Předpoklad:** token už není zkompilovaný ve firmwaru (APK je veřejné), Portenta ho drží v trvalé paměti; nastavení přes USB konzoli nebo z aplikace (`token_set`).

## 8. Testovací varianta

Aplikace existuje ve dvou variantách, které se dají nainstalovat vedle sebe:

| | Provozní | Testovací |
|---|---|---|
| Kde vzniká | větev `main` | větev `test` |
| Název na tabletu | Pražička | Pražička TEST |
| Barevné odlišení | standardní | výrazný pruh „TEST“ na všech obrazovkách |
| Kanál aktualizací | jen stabilní vydání | testovací vydání |
| Testovací nástroje | nejsou | obrazovka Test |

**Obrazovka Test** (jen testovací varianta):

- **Simulace na straně firmwaru** – příkazy `sim_flame`, `sim_temp`, `sim_vfd`, `sim_di`, `sim_reset` z API bodu 12 (plamen nechytí, teploty včetně neplatného čtení, poruchy měničů, simulovaná ztráta STOP/PSU) a přehled aktivních poruch ze `status.sim`.
- **Simulace na straně aplikace**:
  - výpadek spojení: aplikace přestane posílat `ping` a příkazy na zvolenou dobu (např. 5 s – obnoví se v okně, 20 s – panika),
  - úplné odpojení a znovupřipojení,
  - zpožděné odpovědi.
- Ruční odeslání libovolné zprávy JSON a přehled surového provozu (pro ladění kontraktu).

**Vestavěný simulátor Portenty** (jen testovací varianta, demo bez desky) – tepelný model:
- vzduch (okolí, TP1) drží kolem **25 °C** po celou dobu (jen malý šum),
- odtah (komín, TP2) sleduje teplotu zrna s odchylkou nejvýš **±10 °C**,
- zrno se ohřívá z pokojové teploty; PID předehřevu a ladění musí cíl skutečně dosáhnout,
- propad teploty zrna po vsypání.

**Povolení nástrojů podle simulace ve firmwaru (API 1.8, bod 12.4)** – každý zvlášť:
- simulace teplot (`sim_temp:true`): teploty, plamen, ztráta STOP/PSU, výpadek spojení,
- simulace měničů (`sim_vfd:true`): poruchy měničů; bez ní (testovací firmware s emulátorem měničů na PC) se poruchy měničů vyvolávají v emulátoru,
- zrušení všech poruch: aspoň jedna simulace.

**Ochrana před použitím na skutečné pražičce:** testovací nástroje, které ovlivňují pražičku (simulace výpadku spojení, `sim_*`), jsou povolené **jen podle simulace, kterou Portenta hlásí v `hello_ack`** (viz výše). Proti firmwaru bez simulace funguje testovací varianta jako provozní, jen s pruhem „TEST“.

Aplikace v `hello` posílá `"variant":"release"` nebo `"variant":"test"` (API bod 4.1). Firmware variantu jen zaznamená do logu a `diag`, žádná práva navíc nedává.

## 8b. Verze 0.3 – nastavená teplota, měkký strop, bang-bang, varianty (schváleno obsluhou 2. 1. 2027)

Rozhraní: API 1.18–1.19, bod 8.4a (funkce `onoff` a `ceiling`). Bez těchto funkcí ve firmwaru aplikace volby skryje nebo zakáže.

- **Nastavená teplota vedle aktuální** (panel hodnot, u velkého čísla teploty zrna): v automatu cíl, v ručním režimu měkký strop. Bez hodnoty „–“; klepnutí nastaví aktuální teplotu zrna (zaokrouhlenou) a otevře okno (−/+, zrušit = „–“).
- **Měkký strop v ručním režimu** (Zapálit ručně i ruční pražení): při dosažení Portenta stáhne plyn na „Plyn vypnuto“ (modul hořáku zůstává zapnutý), pod „strop − hystereze“ vrátí plyn z táhla; u nastavené teploty se pak ukáže „strop · plyn stažen“. Pohyb táhla během stažení se jen uloží. Hlídá Portenta (`ceiling_set`). Při vsypání aplikace strop zruší na „–“.
- **Řízení automatu: PID / bang-bang** (Nastavení → Řízení teploty): bang-bang = pod „cíl − hystereze“ plyn „Plyn zapnuto“, při cíli „Plyn vypnuto“ (modul zapnutý; výchozí 10 %, nulu až po ověření na pražičce). Volba, oba plyny a hystereze se ukládají do Portenty (`ctrl_cfg_set save:true`) a platí i bez tabletu; aplikace je po připojení načte (`ctrl_cfg_get`). Změny se slučují a Portenta ukládá nejvýš 1× za 10 s – při `busy` aplikace počká a pošle poslední hodnoty znovu. **Jedna hystereze** (0,5–20 °C po 0,5) pro bang-bang i strop. Předehřev se řídí zvoleným algoritmem.
- **Dialog Zapálit:** Ručně (strop nebo „–“) / Automat (cíl). Bez záznamu (standby).
- **Přepínání variant** (Nastavení → „Varianta aplikace“): Provozní (větev `main`, stabilní vydání `vX.Y.Z`) / Testovací (větev `test`, `vX.Y.Z-test.N`). Jsou to **dvě samostatné aplikace** (`cz.prazicka` a `cz.prazicka.test`) vedle sebe, každá s vlastními daty. Přepnutí stáhne poslední vydání zvolené větve a nabídne instalaci, pak otevření druhé aplikace; data jde přenést zálohou (token se zadává znovu). Když vydání zvolené větve neexistuje (provozní zatím žádné), aplikace to oznámí a nic nemění.

## 9a. Další verze (připraveno, ve verzi 0.2 skryté)

- Řízení teploty během pražení (PID na cílovou teplotu, „Řídit teplotou“, zobrazení režimu).
- Spouštění receptur (poloautomat v Portentě). Úpravy receptur fungují už ve verzi 0.2.
- Případně automatické značky (obrat, Maillard podle teploty) – ve verzi 0.2 obsluha výslovně nechce nic automatického.

## 9. Otevřené body

- Technologie: navrženo **Kotlin + Jetpack Compose**, knihovna pro živý graf k výběru (musí zvládnout 2 Hz × několik křivek × 20 min plynule).
- Export do `.alog` – proveditelnost.
- Úložiště receptur a záznamů jen v tabletu, nebo i záloha mimo něj (např. do složky ve sdíleném úložišti).
- Minimální verze Androidu podle konkrétního tabletu.
