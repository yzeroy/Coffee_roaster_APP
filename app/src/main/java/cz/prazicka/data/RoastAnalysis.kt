package cz.prazicka.data

import kotlin.math.abs

/**
 * Výpočty z průběhu pražení, které dělá aplikace (Portenta posílá jen RoR zrna):
 * RoR odtahu, předpověď teploty zrna, stopky a délky úseků mezi událostmi.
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
     * Události, které dělí pražení na úseky: stopky běží od Vsypání a každá další z nich je vynuluje (verze 0.2).
     * Poznámka ani značky předehřevu stopky nenulují.
     */
    val lapEvents = setOf("charge", "tp", "maillard", "maillard_end", "fc_start", "fc_end", "sc_start", "drop")

    data class Clock(
        /** Celkový čas pražení od vsypání (s), null před vsypáním. */
        val total: Double?,
        /** Stopky od poslední události (s), null před vsypáním. */
        val lap: Double?,
        /** Událost, od které stopky běží. */
        val lapFrom: String?,
    )

    /** Úsek mezi dvěma po sobě jdoucími událostmi (od vsypání do vysypání). */
    data class Segment(val from: Mark, val to: Mark) {
        val duration: Double get() = to.t - from.t
    }

    /** Události od vsypání do vysypání v časovém pořadí (každá jen poprvé). */
    private fun lapMarks(marks: List<Mark>): List<Mark> {
        val charge = marks.firstOrNull { it.event == "charge" } ?: return emptyList()
        val drop = marks.firstOrNull { it.event == "drop" && it.t >= charge.t }
        return marks.filter { it.event in lapEvents && it.t >= charge.t && (drop == null || it.t <= drop.t) }
            .sortedBy { it.t }
            .distinctBy { it.event }
    }

    /** Čas pražení a stopky v čase [now]. Před vsypáním (předehřev) neběží nic, po vysypání se oboje zastaví. */
    fun clock(marks: List<Mark>, now: Double): Clock {
        val lm = lapMarks(marks)
        val charge = lm.firstOrNull() ?: return Clock(null, null, null)
        val drop = lm.lastOrNull()?.takeIf { it.event == "drop" }
        val end = drop?.t ?: now
        // po vysypání ukazují stopky délku posledního úseku před vysypáním
        val from = lm.lastOrNull { it.event != "drop" && it.t <= end } ?: charge
        return Clock((end - charge.t).coerceAtLeast(0.0), (end - from.t).coerceAtLeast(0.0), from.event)
    }

    /** Vývoj (DTR, jako v Artisanu): podíl času od začátku 1. cracku na celkovém čase od vsypání. */
    data class Dtr(val pct: Double, val devS: Double)

    /**
     * DTR = (konec − 1. crack) ÷ (konec − vsypání) × 100 %, konec = vysypání, během pražení aktuální čas [now].
     * Null bez vsypání nebo 1. cracku.
     */
    fun dtr(marks: List<Mark>, now: Double): Dtr? {
        val charge = marks.firstOrNull { it.event == "charge" } ?: return null
        val fc = marks.firstOrNull { it.event == "fc_start" && it.t >= charge.t } ?: return null
        val end = marks.firstOrNull { it.event == "drop" && it.t >= charge.t }?.t ?: now
        val total = end - charge.t
        if (total <= 0.0) return null
        val dev = (end - fc.t).coerceAtLeast(0.0)
        return Dtr(dev / total * 100.0, dev)
    }

    /**
     * Kam nakreslit popisek v grafu: posune ho dovnitř plochy [width]×[height], nebo vrátí null, když se
     * nevejde. Kreslení textu mimo plochu Android neumí (aplikace by spadla, např. při přiblížení grafu).
     */
    fun labelAt(x: Float, y: Float, width: Float, height: Float, minRoom: Float = 12f): Pair<Float, Float>? {
        if (width <= minRoom || height <= minRoom) return null
        if (x.isNaN() || y.isNaN() || x >= width - minRoom || y >= height - minRoom) return null
        return x.coerceAtLeast(0f) to y.coerceAtLeast(0f)
    }

    /** Úseky mezi událostmi – jejich délky se vypisují do grafu. */
    fun segments(marks: List<Mark>): List<Segment> = lapMarks(marks).zipWithNext { a, b -> Segment(a, b) }

    /** Najde v seznamu značku odpovídající [m] (stejná událost, nejbližší čas do [tol] s). */
    fun find(marks: List<Mark>, m: Mark, offset: Double = 0.0, tol: Double = 2.0): Mark? =
        marks.filter { it.event == m.event && abs(it.t - (m.t + offset)) <= tol }.minByOrNull { abs(it.t - (m.t + offset)) }
}
