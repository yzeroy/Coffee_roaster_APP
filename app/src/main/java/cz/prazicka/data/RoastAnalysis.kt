package cz.prazicka.data

import kotlin.math.abs

/**
 * Výpočty z průběhu pražení, které dělá aplikace (Portenta posílá jen RoR zrna):
 * RoR odtahu, předpověď teploty zrna, automatické značky (obrat, Maillard), stopky.
 * Čistý Kotlin – testuje se bez Androidu.
 */
object RoastAnalysis {
    /** Okno pro RoR odtahu (s) – stejné jako výchozí `ror_window_s` Portenty. */
    const val ROR_WINDOW_S = 30.0

    /** Jak daleko dopředu kreslit předpověď teploty zrna (s). */
    const val PREDICT_S = 60.0

    /**
     * RoR (°C/min) zvolené veličiny: sklon přímky proložené vzorky v okně [ROR_WINDOW_S] před každým vzorkem.
     * Výsledek je (čas, RoR) jen tam, kde je v okně dost platných hodnot.
     */
    fun ror(samples: List<Sample>, value: (Sample) -> Double?, windowS: Double = ROR_WINDOW_S): List<Pair<Double, Double>> {
        val pts = samples.mapNotNull { s -> value(s)?.let { s.t to it } }
        if (pts.size < 3) return emptyList()
        val out = ArrayList<Pair<Double, Double>>(pts.size)
        var from = 0
        for (i in pts.indices) {
            val t = pts[i].first
            while (pts[from].first < t - windowS) from++
            val n = i - from + 1
            if (n < 3 || t - pts[from].first < windowS * 0.5) continue
            var st = 0.0; var sv = 0.0
            for (k in from..i) { st += pts[k].first; sv += pts[k].second }
            val mt = st / n; val mv = sv / n
            var num = 0.0; var den = 0.0
            for (k in from..i) {
                val dt = pts[k].first - mt
                num += dt * (pts[k].second - mv)
                den += dt * dt
            }
            if (den > 0) out.add(t to num / den * 60.0)
        }
        return out
    }

    /**
     * Předpověď teploty zrna podle současného stoupání: přímka z posledního bodu s RoR zrna,
     * [PREDICT_S] sekund dopředu. Null, když není teplota nebo RoR.
     */
    fun predict(samples: List<Sample>, aheadS: Double = PREDICT_S): Pair<Pair<Double, Double>, Pair<Double, Double>>? {
        val last = samples.lastOrNull() ?: return null
        val bt = last.bt ?: return null
        val ror = last.ror ?: return null
        return (last.t to bt) to (last.t + aheadS to bt + ror * aheadS / 60.0)
    }

    /**
     * Nové automatické značky, které podle průběhu ještě chybí (vše po vsypání, před vysypáním):
     * - `tp` obrat – nejnižší teplota zrna po vsypání, zapíše se, až teplota stoupne o 1 °C nad minimum,
     * - `maillard` – zrno po obratu dosáhlo [maillardStart],
     * - `maillard_end` – zrno dosáhlo [maillardEnd], nebo 1. crack přišel dřív.
     */
    fun autoMarks(samples: List<Sample>, marks: List<Mark>, maillardStart: Double, maillardEnd: Double): List<Mark> {
        val charge = marks.firstOrNull { it.event == "charge" }?.t ?: return emptyList()
        if (marks.any { it.event == "drop" }) return emptyList()
        val after = samples.filter { it.t >= charge && it.bt != null }
        val last = after.lastOrNull() ?: return emptyList()
        val out = ArrayList<Mark>()

        var tp = marks.firstOrNull { it.event == "tp" }
        if (tp == null && last.t - charge >= 20.0) {
            val min = after.minByOrNull { it.bt!! }!!
            if (min.t > charge + 5.0 && last.bt!! >= min.bt!! + 1.0) {
                tp = Mark("tp", min.t, min.bt)
                out.add(tp)
            }
        }

        var ms = marks.firstOrNull { it.event == "maillard" }
        if (ms == null && (tp != null || last.t - charge >= 180.0)) {
            val from = tp?.t ?: charge
            after.firstOrNull { it.t >= from && it.bt!! >= maillardStart }?.let {
                ms = Mark("maillard", it.t, it.bt)
                out.add(ms!!)
            }
        }

        val m = ms
        if (m != null && marks.none { it.event == "maillard_end" }) {
            val byTemp = after.firstOrNull { it.t > m.t && it.bt!! >= maillardEnd }
            val fc = marks.firstOrNull { it.event == "fc_start" && it.t > m.t }
            val end = when {
                byTemp != null && fc != null -> if (byTemp.t <= fc.t) Mark("maillard_end", byTemp.t, byTemp.bt) else Mark("maillard_end", fc.t, fc.bt)
                byTemp != null -> Mark("maillard_end", byTemp.t, byTemp.bt)
                fc != null -> Mark("maillard_end", fc.t, fc.bt)
                else -> null
            }
            end?.let { out.add(it) }
        }
        return out
    }

    /** Stopky: události, od kterých se počítá (spouští je 1. crack, každá další je vynuluje). */
    val lapEvents = setOf("fc_start", "fc_end", "sc_start", "drop")

    data class Clock(
        /** Celkový čas pražení od vsypání (s), null před vsypáním. */
        val total: Double?,
        /** Stopky od poslední události po 1. cracku (s), null před 1. crackem. */
        val lap: Double?,
        /** Událost, od které stopky běží. */
        val lapFrom: String?,
    )

    /** Čas pražení a stopky v čase [now]; po vysypání se oboje zastaví. */
    fun clock(marks: List<Mark>, now: Double): Clock {
        val charge = marks.firstOrNull { it.event == "charge" }?.t ?: return Clock(null, null, null)
        val drop = marks.firstOrNull { it.event == "drop" && it.t >= charge }?.t
        val end = drop ?: now
        val fc = marks.firstOrNull { it.event == "fc_start" && it.t >= charge } ?: return Clock(end - charge, null, null)
        val last = marks.filter { it.event in lapEvents && it.t >= fc.t && it.t <= end }.maxByOrNull { it.t } ?: fc
        // vysypání stopky zastaví – ukazují čas od poslední události před vysypáním
        val from = if (last.event == "drop") marks.filter { it.event in lapEvents && it.event != "drop" && it.t >= fc.t && it.t <= end }.maxByOrNull { it.t } ?: fc else last
        return Clock(end - charge, (end - from.t).coerceAtLeast(0.0), from.event)
    }

    /** Najde v seznamu značku odpovídající [m] (stejná událost, nejbližší čas do [tol] s). */
    fun find(marks: List<Mark>, m: Mark, offset: Double = 0.0, tol: Double = 2.0): Mark? =
        marks.filter { it.event == m.event && abs(it.t - (m.t + offset)) <= tol }.minByOrNull { abs(it.t - (m.t + offset)) }
}
