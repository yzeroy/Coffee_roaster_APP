package cz.prazicka.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import cz.prazicka.data.RoastAnalysis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.prazicka.data.Mark
import cz.prazicka.data.Sample
import cz.prazicka.protocol.Texts
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Které křivky lze skrýt v nastavení. */
object Curves {
    const val BT = "bt"
    const val SP = "sp"
    const val AIR = "air"
    const val EXH = "exh"
    const val ROR = "ror"
    const val ROR_EXH = "ror_exh"
    const val PRED = "pred"
    const val GAS = "gas"
    val all = listOf(
        BT to "Zrno", SP to "Křivka / cíl", AIR to "Vzduch (okolí)", EXH to "Odtah (komín)",
        ROR to "RoR zrna", ROR_EXH to "RoR odtahu", PRED to "Předpověď zrna", GAS to "Plyn",
    )
}

/**
 * Přiblížený výřez grafu: čas [t0]–[t1] (s od vsypání) a svislý výřez [y0]–[y1] jako podíl výchozí výšky
 * (0 = dole, 1 = nahoře). Svislý výřez platí pro teploty i RoR, plyn dole se přibližuje jen v čase.
 */
private data class GraphView(val t0: Double, val t1: Double, val y0: Double, val y1: Double)

/** Rozměry plochy grafu z posledního vykreslení – pro gesta. */
private class PlotGeom {
    var left = 0f; var right = 1f; var top = 0f; var bottom = 1f
    var autoT0 = 0.0; var autoT1 = 720.0
}

/** Krok mřížky, aby na výřez připadlo zhruba [target] čar. */
private fun niceStep(span: Double, steps: List<Double>, target: Int): Double =
    steps.firstOrNull { span / it <= target } ?: steps.last()

/** Poloha značek v grafu z posledního vykreslení – pro klepnutí na značku. */
private class MarkHits {
    var xs: List<Pair<Float, Mark>> = emptyList()
    fun nearest(x: Float, tol: Float): Mark? = xs.minByOrNull { kotlin.math.abs(it.first - x) }?.takeIf { kotlin.math.abs(it.first - x) <= tol }?.second
}

/**
 * Graf pražení: teploty (levá osa), RoR (pravá osa), plyn v pásu dole, značky událostí.
 * Čas na ose X je od vsypání (když je známé), jinak od začátku.
 */
@Composable
fun RoastGraph(
    samples: List<Sample>,
    marks: List<Mark>,
    chargeT: Double?,
    modifier: Modifier = Modifier,
    recipeCurve: ((Double) -> Double)? = null,
    recipeEndT: Double? = null,
    bandTarget: Double? = null,
    hidden: Set<String> = emptySet(),
    minSpan: Double = 720.0,
    /** Klepnutí na svislou značku (posun značky). Null = značky nejsou klikací. */
    onMarkTap: ((Mark) -> Unit)? = null,
) {
    val tm = rememberTextMeasurer()
    val hits = remember { MarkHits() }
    val geom = remember { PlotGeom() }
    // přiblížení: null = celý průběh (u živého grafu se posouvá s časem)
    // čas je od vsypání – po vsypání nebo posunu vsypání se výřez zruší
    var view by remember(chargeT) { mutableStateOf<GraphView?>(null) }
    val tap by rememberUpdatedState(onMarkTap)
    val gestures = Modifier
        .pointerInput(Unit) {
            detectTapGestures(
                onDoubleTap = { view = null },
                onTap = { pos -> hits.nearest(pos.x, 28.dp.toPx())?.let { m -> tap?.invoke(m) } },
            )
        }
        .pointerInput(Unit) {
            // dva prsty = přiblížení kolem místa mezi prsty, tažení = posun
            detectTransformGestures { centroid, pan, zoom, _ ->
                val w = (geom.right - geom.left).coerceAtLeast(1f)
                val h = (geom.bottom - geom.top).coerceAtLeast(1f)
                val cur = view ?: GraphView(geom.autoT0, geom.autoT1, 0.0, 1.0)
                val fx = ((centroid.x - geom.left) / w).toDouble().coerceIn(0.0, 1.0)
                val fy = (1.0 - (centroid.y - geom.top) / h).coerceIn(0.0, 1.0)
                val spanT = ((cur.t1 - cur.t0) / zoom).coerceIn(30.0, 3600.0)
                val spanY = ((cur.y1 - cur.y0) / zoom).coerceIn(0.08, 1.0)
                val tc = cur.t0 + fx * (cur.t1 - cur.t0)
                val yc = cur.y0 + fy * (cur.y1 - cur.y0)
                val t0 = tc - fx * spanT - pan.x / w * spanT
                val y0 = (yc - fy * spanY + pan.y / h * spanY).coerceIn(0.0, 1.0 - spanY)
                view = GraphView(t0, t0 + spanT, y0, y0 + spanY)
            }
        }
    Box(modifier) {
    Canvas(Modifier.fillMaxSize().then(gestures)) {
        val left = 40.dp.toPx()
        val right = size.width - 30.dp.toPx()
        val top = 8.dp.toPx()
        val gasH = size.height * 0.15f
        val plotBottom = size.height - gasH - 26.dp.toPx()
        val gasTop = plotBottom + 22.dp.toPx()
        val gasBottom = size.height - 2.dp.toPx()
        if (right <= left || plotBottom <= top) return@Canvas

        val origin = chargeT ?: (samples.firstOrNull()?.t ?: 0.0)
        val first = (samples.firstOrNull()?.t ?: origin) - origin
        val last = (samples.lastOrNull()?.t ?: origin) - origin
        val autoMin = min(0.0, floor(first / 60.0) * 60.0)
        val autoMax = max(autoMin + minSpan, ceil((last + 60.0) / 60.0) * 60.0)
        geom.left = left; geom.right = right; geom.top = top; geom.bottom = plotBottom
        geom.autoT0 = autoMin; geom.autoT1 = autoMax
        val vw = view
        val tMin = vw?.t0 ?: autoMin
        val tMax = vw?.t1 ?: autoMax
        val fy0 = vw?.y0 ?: 0.0
        val fy1 = vw?.y1 ?: 1.0
        val tLo = 20.0
        val tHi = 260.0

        fun x(t: Double) = left + ((t - tMin) / (tMax - tMin)).toFloat() * (right - left)
        // svislý výřez: podíl výchozí výšky (0–1) → pixel
        fun yF(f: Double) = top + (1f - ((f - fy0) / (fy1 - fy0)).toFloat()) * (plotBottom - top)
        fun yT(v: Double) = yF((v.coerceIn(tLo, tHi) - tLo) / (tHi - tLo))
        fun yR(v: Double) = yF(v.coerceIn(0.0, 30.0) / 30.0)
        fun yG(v: Double) = gasBottom - (v.coerceIn(0.0, 100.0) / 100.0).toFloat() * (gasBottom - gasTop)

        val label = TextStyle(color = C.muted, fontSize = 10.sp)

        // mřížka teplot (krok podle přiblížení)
        val vLo = tLo + fy0 * (tHi - tLo)
        val vHi = tLo + fy1 * (tHi - tLo)
        val stepV = niceStep(vHi - vLo, listOf(5.0, 10.0, 25.0, 50.0), 6)
        var v = ceil(vLo / stepV) * stepV
        while (v <= vHi) {
            val y = yT(v)
            drawLine(C.surface3, Offset(left, y), Offset(right, y), 1f)
            text(tm, v.toInt().toString(), Offset(2f, y - 7.dp.toPx()), label)
            v += stepV
        }
        // RoR osa vpravo
        if (Curves.ROR !in hidden) {
            val rLo = fy0 * 30.0
            val rHi = fy1 * 30.0
            val stepR = niceStep(rHi - rLo, listOf(1.0, 2.0, 5.0, 10.0), 5)
            var r = ceil(rLo / stepR) * stepR
            while (r <= rHi + 1e-6) {
                text(tm, r.toInt().toString(), Offset(right + 4.dp.toPx(), yR(r) - 7.dp.toPx()), label.copy(color = C.ror))
                r += stepR
            }
        }
        // časová mřížka (krok podle přiblížení), u kroku pod minutu i sekundy
        val stepT = niceStep(tMax - tMin, listOf(15.0, 30.0, 60.0, 120.0, 240.0, 480.0), 12)
        var tt = ceil(tMin / stepT) * stepT
        while (tt <= tMax) {
            val xx = x(tt)
            drawLine(C.surface3, Offset(xx, top), Offset(xx, plotBottom), 1f)
            val lbl = if (stepT < 60.0) cz.prazicka.protocol.mmss(tt) else (tt / 60).toInt().toString()
            text(tm, lbl, Offset(xx - 4.dp.toPx(), plotBottom + 3.dp.toPx()), label)
            tt += stepT
        }
        drawLine(C.surface3, Offset(left, gasTop), Offset(right, gasTop), 1f)
        drawLine(C.surface3, Offset(left, gasBottom), Offset(right, gasBottom), 1f)
        text(tm, "plyn", Offset(2f, gasTop + 2.dp.toPx()), label)

        clipRect(left, top, right, size.height) {
        // pásmo předehřevu ±3 °C
        if (bandTarget != null) {
            val y1 = max(yT(bandTarget + 3), top)
            val y2 = min(yT(bandTarget - 3), plotBottom)
            drawRect(C.bt.copy(alpha = 0.14f), Offset(left, y1), Size(right - left, y2 - y1))
        }

        // plyn
        if (Curves.GAS !in hidden) {
            val pts = samples.mapNotNull { s -> s.gas?.let { (s.t - origin) to it } }
            if (pts.size >= 2) {
                val area = Path()
                area.moveTo(x(pts.first().first), gasBottom)
                pts.forEach { (t, g) -> area.lineTo(x(t), yG(g)) }
                area.lineTo(x(pts.last().first), gasBottom)
                area.close()
                drawPath(area, C.gasFill)
            }
        }

        }
        // křivky a značky jen v ploše teplot (při přiblížení nepřetékají do pásu plynu)
        clipRect(left, top, right, plotBottom + 1f) {
        // křivka receptury nebo cíl
        if (Curves.SP !in hidden) {
            if (recipeCurve != null) {
                val p = Path()
                var t = 0.0
                val end = min(tMax, max(recipeEndT ?: tMax, 0.0) + 120.0)
                var firstPt = true
                while (t <= end) {
                    val px = x(t)
                    val py = yT(recipeCurve(t))
                    if (firstPt) p.moveTo(px, py) else p.lineTo(px, py)
                    firstPt = false
                    t += 5.0
                }
                drawPath(p, C.sp.copy(alpha = 0.75f), style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
            } else {
                series(samples, origin, { it.sp }, ::x, ::yT, C.sp.copy(alpha = 0.75f), 1.5.dp.toPx(), dashed = true)
            }
        }

        if (Curves.EXH !in hidden) series(samples, origin, { it.exh }, ::x, ::yT, C.exh, 2.dp.toPx())
        if (Curves.AIR !in hidden) series(samples, origin, { it.air }, ::x, ::yT, C.air, 2.dp.toPx())
        if (Curves.ROR !in hidden) series(samples, origin, { it.ror }, ::x, ::yR, C.ror, 2.dp.toPx())
        // RoR odtahu počítá aplikace (Portenta posílá jen RoR zrna)
        if (Curves.ROR_EXH !in hidden) {
            val pts = RoastAnalysis.ror(samples, { it.exh })
            if (pts.size >= 2) {
                val p = Path()
                pts.forEachIndexed { i, (t, r) -> if (i == 0) p.moveTo(x(t - origin), yR(r)) else p.lineTo(x(t - origin), yR(r)) }
                drawPath(p, C.exh.copy(alpha = 0.8f), style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))))
            }
        }
        if (Curves.BT !in hidden) series(samples, origin, { it.bt }, ::x, ::yT, C.bt, 3.dp.toPx())
        // předpověď teploty zrna podle současného stoupání – kousek před aktuální bod
        if (Curves.PRED !in hidden && Curves.BT !in hidden && marks.none { it.event == "drop" }) {
            RoastAnalysis.predict(samples)?.let { (a, b) ->
                drawLine(
                    C.bt.copy(alpha = 0.55f), Offset(x(a.first - origin), yT(a.second)), Offset(x(b.first - origin), yT(b.second)),
                    2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
                )
                drawCircle(C.bt.copy(alpha = 0.55f), 3.dp.toPx(), Offset(x(b.first - origin), yT(b.second)))
            }
        }

        // Maillardova fáze: podbarvené pásmo mezi značkami Maillard a Konec Maillarda (zapisuje obsluha)
        val mStart = marks.firstOrNull { it.event == "maillard" }
        if (mStart != null) {
            val mEnd = marks.firstOrNull { it.event == "maillard_end" && it.t >= mStart.t }
            val endT = mEnd?.t ?: samples.lastOrNull()?.t ?: mStart.t
            val x1 = x(mStart.t - origin)
            val x2 = x(endT - origin)
            drawRect(C.ror.copy(alpha = 0.07f), Offset(x1, top), Size(max(0f, x2 - x1), plotBottom - top))
        }

        // délky úseků mezi událostmi (od vsypání do vysypání) – dole mezi značkami, jen když se vejdou
        val segStyle = TextStyle(color = C.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        RoastAnalysis.segments(marks).forEach { seg ->
            val x1 = x(seg.from.t - origin)
            val x2 = x(seg.to.t - origin)
            val label = cz.prazicka.protocol.mmss(seg.duration)
            val w = tm.measure(label, segStyle).size.width
            if (x2 - x1 >= w + 8.dp.toPx()) {
                val y = plotBottom - 20.dp.toPx()
                drawLine(C.muted.copy(alpha = 0.6f), Offset(x1 + 2.dp.toPx(), y + 8.dp.toPx()), Offset(x2 - 2.dp.toPx(), y + 8.dp.toPx()), 1.dp.toPx())
                val cx = (x1 + x2) / 2 - w / 2
                drawRect(C.bg.copy(alpha = 0.85f), Offset(cx - 3.dp.toPx(), y), Size(w + 6.dp.toPx(), 16.dp.toPx()))
                text(tm, label, Offset(cx, y), segStyle)
            }
        }

        // značky
        hits.xs = marks.map { x(it.t - origin) to it }
        marks.forEachIndexed { i, m ->
            val xx = x(m.t - origin)
            val col = when (m.event) {
                "fc_start", "fc_end", "sc_start", "maillard", "maillard_end" -> C.ror
                "tp" -> C.air
                "preheat", "preheat_hold", "charge_ready" -> C.btSoft
                "charge" -> C.ok
                "note" -> C.purple
                else -> C.muted
            }
            drawLine(col, Offset(xx, top), Offset(xx, plotBottom), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            val name = if (m.event == "note" && m.text.isNotBlank()) m.text.take(18) else Texts.roastEvent(m.event)
            text(tm, name, Offset(xx + 4.dp.toPx(), top + 4.dp.toPx() + (i % 3) * 16.dp.toPx()), TextStyle(color = col, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
        }

        // aktuální bod
        samples.lastOrNull()?.let { s ->
            val b = s.bt
            if (b != null && Curves.BT !in hidden) {
                drawCircle(C.bt, 5.dp.toPx(), Offset(x(s.t - origin), yT(b)))
                drawCircle(C.bg, 5.dp.toPx(), Offset(x(s.t - origin), yT(b)), style = Stroke(2.dp.toPx()))
            }
        }
        }
    }
    // přiblížený graf: tlačítko zpět na celý průběh (totéž dělá dvojí klepnutí)
    if (view != null) {
        SecondaryButton("⤢ Celý průběh", { view = null }, Modifier.align(Alignment.TopEnd).padding(end = 34.dp, top = 4.dp), height = 32.dp)
    }
    }
}

private fun DrawScope.text(tm: TextMeasurer, s: String, at: Offset, style: TextStyle) {
    // mimo plochu (přiblížený graf) se nekreslí – drawText by se zápornou šířkou spadl
    val (px, py) = RoastAnalysis.labelAt(at.x, at.y, size.width, size.height) ?: return
    drawText(textMeasurer = tm, text = s, topLeft = Offset(px, py), style = style)
}

private fun DrawScope.series(
    samples: List<Sample>,
    origin: Double,
    value: (Sample) -> Double?,
    x: (Double) -> Float,
    y: (Double) -> Float,
    color: Color,
    width: Float,
    dashed: Boolean = false,
) {
    val p = Path()
    var penDown = false
    var lastT = Double.NaN
    val gapLimit = gapLimit(samples)
    for (s in samples) {
        val v = value(s)
        val gap = !lastT.isNaN() && s.t - lastT > gapLimit
        if (v == null || gap) penDown = false
        if (v != null) {
            val px = x(s.t - origin)
            val py = y(v)
            if (penDown) p.lineTo(px, py) else p.moveTo(px, py)
            penDown = true
        }
        lastT = s.t
    }
    drawPath(
        p, color,
        style = Stroke(width = width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(14f, 10f)) else null),
    )
}

/**
 * Mezera v záznamu (výpadek spojení): víc než 3 s, nebo víc než 4× obvyklý rozestup vzorků.
 * Zrychlená simulace posílá vzorky po delším simulovaném čase – to mezera není.
 */
private fun gapLimit(samples: List<Sample>): Double {
    if (samples.size < 3) return 3.0
    val from = maxOf(1, samples.size - 60)
    val d = (from until samples.size).map { samples[it].t - samples[it - 1].t }.filter { it > 0 }.sorted()
    if (d.isEmpty()) return 3.0
    return maxOf(3.0, d[d.size / 2] * 4.0)
}
