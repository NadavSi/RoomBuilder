package com.roombuilder.app.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.roombuilder.app.model.BuildPlan
import com.roombuilder.app.model.Units

/**
 * Third-angle working drawing: front elevation, right-side elevation and plan, each to the same
 * scale, with overall dimensions and P-numbers on the front view.
 */
object Blueprint {
    class Style(val bg: Int, val fill: Int, val line: Int, val dim: Int, val text: Int, val grid: Int?)

    val SCREEN = Style(
        bg = Color.rgb(29, 58, 95), fill = Color.rgb(39, 74, 115), line = Color.WHITE,
        dim = Color.rgb(176, 208, 240), text = Color.WHITE, grid = Color.argb(28, 255, 255, 255),
    )
    val PAPER = Style(
        bg = Color.WHITE, fill = Color.rgb(246, 243, 236), line = Color.BLACK,
        dim = Color.rgb(70, 70, 70), text = Color.BLACK, grid = null,
    )

    /** [ts] scales text and strokes: 1 = screen pixels at ~1 dp, PDF uses ~0.8. */
    fun draw(c: Canvas, plan: BuildPlan, r: RectF, st: Style, ts: Float) {
        val boxes = plan.placed()
        val bg = Paint().apply { color = st.bg }
        c.drawRect(r, bg)
        st.grid?.let { g ->
            val gp = Paint().apply { color = g; strokeWidth = 1f }
            val step = 24f * ts
            var x = r.left; while (x < r.right) { c.drawLine(x, r.top, x, r.bottom, gp); x += step }
            var y = r.top; while (y < r.bottom) { c.drawLine(r.left, y, r.right, y, gp); y += step }
        }
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.text; textSize = 15f * ts; typeface = Typeface.DEFAULT_BOLD }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.text; textSize = 10.5f * ts }
        val m = 12f * ts
        c.drawText(plan.title, r.left + m, r.top + m + title.textSize, title)
        val b = boxes.bounds()
        val sub = "Dimensions in ${Units.unit.label}" + (b?.let { " · ${Units.dims(it.w, it.h, it.d)} (W × H × D)" } ?: "")
        c.drawText(sub, r.left + m, r.top + m + title.textSize + small.textSize * 1.5f, small)
        if (b == null) {
            c.drawText("This plan has no part positions, so there's nothing to draw.", r.left + m, r.centerY(), small)
            return
        }

        val headH = m + title.textSize + small.textSize * 2.2f
        val dimPad = 30f * ts
        // bays: the openings between full-height uprights (sides, dividers), dimensioned along the top
        val uprights = boxes.map { it.box }.filter { !it.tilted && it.h >= b.h * 0.6 && it.w <= 80 && it.d >= b.d * 0.4 }
            .map { it.x to it.x + it.w }.sortedBy { it.first }
            .fold(mutableListOf<Pair<Double, Double>>()) { acc, iv ->
                if (acc.isNotEmpty() && iv.first <= acc.last().second + 1) acc[acc.lastIndex] = acc.last().first to maxOf(acc.last().second, iv.second)
                else acc += iv
                acc
            }
        val bays = uprights.zipWithNext { l, r -> l.second to r.first }.filter { it.second - it.first > 60 }
        val labelH = 16f * ts + if (bays.isNotEmpty()) dimPad * 0.75f else 0f
        val gap = 26f * ts
        val availW = r.width() - 2 * m - dimPad - gap
        val availH = r.height() - headH - m - 2 * (dimPad + labelH) - gap
        val s = minOf(availW / (b.w + b.d).toFloat(), availH / (b.h + b.d).toFloat())
        if (s <= 0f) return

        val fx = r.left + m + dimPad
        val fyTop = r.top + headH + labelH
        val fyBot = fyTop + b.h.toFloat() * s
        val sx0 = fx + b.w.toFloat() * s + gap
        val pyTop = fyBot + dimPad + labelH + gap * 0.4f

        val fill = Paint().apply { style = Paint.Style.FILL; color = st.fill }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = st.line; strokeWidth = 1.2f * ts }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.text; textSize = 11f * ts; typeface = Typeface.DEFAULT_BOLD }

        val path = Path()
        /** A part's outline in one view: the hull of its corners, each mapped by [at] to the page. */
        fun outline(q: com.roombuilder.app.model.Box3, at: (DoubleArray) -> Pair<Float, Float>) {
            val h = hull(q.corners().map(at))
            path.reset(); path.moveTo(h[0].first, h[0].second); for (k in 1 until h.size) path.lineTo(h[k].first, h[k].second); path.close()
            c.drawPath(path, fill); c.drawPath(path, line)
        }

        // Front and side views end at the floor: a sloped piece's corner that dips below it is cut off
        // there (its level cut), so it doesn't run into the dimensions.
        c.save()
        c.clipRect(r.left, r.top, r.right, fyBot + line.strokeWidth / 2)
        // FRONT: x right, y up; nearer (larger z) drawn last
        boxes.sortedBy { it.box.hi()[2] }.forEach { p ->
            outline(p.box) { v -> fx + (v[0] - b.minX).toFloat() * s to fyBot - (v[1] - b.minY).toFloat() * s }
        }
        // SIDE from the right: screen x runs front → back
        boxes.sortedBy { it.box.hi()[0] }.forEach { p ->
            outline(p.box) { v -> sx0 + (b.maxZ - v[2]).toFloat() * s to fyBot - (v[1] - b.minY).toFloat() * s }
        }
        c.restore()
        // PLAN from above: back at the top, front at the bottom
        boxes.sortedBy { it.box.hi()[1] }.forEach { p ->
            outline(p.box) { v -> fx + (v[0] - b.minX).toFloat() * s to pyTop + (v[2] - b.minZ).toFloat() * s }
        }

        // P-numbers on the front view, only where that part's front face is the visible one
        val fronts = boxes.map { p -> hull(p.box.corners().map { it[0].toFloat() to it[1].toFloat() }) }
        boxes.forEachIndexed { i, p ->
            val q = p.box
            val cx = q.x + q.w / 2; val cy = q.y + q.h / 2; val front = q.hi()[2]
            val covered = boxes.indices.any { j ->
                j != i && boxes[j].box.hi()[2] > front + 0.5 && inside(fronts[j], cx.toFloat(), cy.toFloat())
            }
            if (covered) return@forEachIndexed
            // a part tilted about z keeps its own width and height in this view, turned
            val (wPx, hPx) = when {
                !q.tilted || q.tiltAxis == 'z' -> q.w.toFloat() * s to q.h.toFloat() * s
                else -> q.w.toFloat() * s to (q.hi()[1] - q.lo()[1]).toFloat() * s
            }
            val txt = "P${p.part + 1}"
            val tw = label.measureText(txt)
            if (tw < wPx - 6 * ts && label.textSize < hPx - 4 * ts) {
                val tx = fx + (cx - b.minX).toFloat() * s; val ty = fyBot - (cy - b.minY).toFloat() * s
                val pad = 3f * ts
                c.drawRoundRect(tx - tw / 2 - pad, ty - label.textSize / 2 - pad, tx + tw / 2 + pad, ty + label.textSize / 2 + pad,
                    3f * ts, 3f * ts, bg)
                c.drawText(txt, tx - tw / 2, ty + label.textSize * 0.36f, label)
            }
        }

        val viewLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.dim; textSize = 10f * ts; letterSpacing = 0.08f }
        c.drawText("FRONT", fx, fyTop - labelH + 11f * ts, viewLabel)
        c.drawText("SIDE (FROM RIGHT)", sx0, fyTop - labelH + 11f * ts, viewLabel)
        c.drawText("PLAN (FROM ABOVE)", fx, pyTop - 5f * ts, viewLabel)

        val dp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.dim; strokeWidth = 1f * ts; textSize = 10.5f * ts }
        // overall width under the front view, height to its left, depth under the side view
        hDim(c, fx, fx + b.w.toFloat() * s, fyBot + dimPad * 0.6f, fyBot, Units.num(b.w), dp, ts)
        // inside width of each bay, above the front view
        bays.forEach { (l, r) ->
            val x0 = fx + (l - b.minX).toFloat() * s; val x1 = fx + (r - b.minX).toFloat() * s
            val txt = Units.num(r - l)
            if (dp.measureText(txt) < x1 - x0 - 4 * ts) hDimUp(c, x0, x1, fyTop - dimPad * 0.4f, fyTop, txt, dp, ts)
        }
        vDim(c, fyTop, fyBot, fx - dimPad * 0.6f, fx, Units.num(b.h), dp, ts)
        hDim(c, sx0, sx0 + b.d.toFloat() * s, fyBot + dimPad * 0.6f, fyBot, Units.num(b.d), dp, ts)
        vDim(c, pyTop, pyTop + b.d.toFloat() * s, fx - dimPad * 0.6f, fx, Units.num(b.d), dp, ts)
    }

    /** Convex hull of [pts], anticlockwise (monotone chain). */
    internal fun hull(pts: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val p = pts.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        if (p.size < 3) return p
        fun cross(o: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>) =
            (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)
        val h = ArrayList<Pair<Float, Float>>()
        for (pass in 0..1) {
            val start = h.size
            for (q in if (pass == 0) p else p.reversed()) {
                while (h.size >= start + 2 && cross(h[h.size - 2], h[h.size - 1], q) <= 0) h.removeAt(h.size - 1)
                h += q
            }
            h.removeAt(h.size - 1)
        }
        return h
    }

    /** Whether (x, y) is strictly inside the anticlockwise convex polygon [poly]. */
    private fun inside(poly: List<Pair<Float, Float>>, x: Float, y: Float): Boolean {
        if (poly.size < 3) return false
        for (k in poly.indices) {
            val a = poly[k]; val b = poly[(k + 1) % poly.size]
            if ((b.first - a.first) * (y - a.second) - (b.second - a.second) * (x - a.first) <= 0) return false
        }
        return true
    }

    private fun tick(c: Canvas, x: Float, y: Float, p: Paint, ts: Float) {
        val k = 3.5f * ts
        c.drawLine(x - k, y + k, x + k, y - k, p)
    }

    private fun hDim(c: Canvas, x0: Float, x1: Float, y: Float, from: Float, text: String, p: Paint, ts: Float) {
        c.drawLine(x0, from + 3 * ts, x0, y + 4 * ts, p)
        c.drawLine(x1, from + 3 * ts, x1, y + 4 * ts, p)
        c.drawLine(x0, y, x1, y, p)
        tick(c, x0, y, p, ts); tick(c, x1, y, p, ts)
        val tw = p.measureText(text)
        c.drawText(text, (x0 + x1) / 2 - tw / 2, y - 3 * ts, p)
    }

    /** A dimension above the drawing, extension lines going down to it. */
    private fun hDimUp(c: Canvas, x0: Float, x1: Float, y: Float, to: Float, text: String, p: Paint, ts: Float) {
        c.drawLine(x0, y - 4 * ts, x0, to - 2 * ts, p)
        c.drawLine(x1, y - 4 * ts, x1, to - 2 * ts, p)
        c.drawLine(x0, y, x1, y, p)
        tick(c, x0, y, p, ts); tick(c, x1, y, p, ts)
        val tw = p.measureText(text)
        c.drawText(text, (x0 + x1) / 2 - tw / 2, y - 3 * ts, p)
    }

    private fun vDim(c: Canvas, y0: Float, y1: Float, x: Float, from: Float, text: String, p: Paint, ts: Float) {
        c.drawLine(from - 3 * ts, y0, x - 4 * ts, y0, p)
        c.drawLine(from - 3 * ts, y1, x - 4 * ts, y1, p)
        c.drawLine(x, y0, x, y1, p)
        tick(c, x, y0, p, ts); tick(c, x, y1, p, ts)
        val tw = p.measureText(text)
        c.save()
        c.rotate(-90f, x - 3 * ts, (y0 + y1) / 2 + tw / 2)
        c.drawText(text, x - 3 * ts, (y0 + y1) / 2 + tw / 2, p)
        c.restore()
    }
}
