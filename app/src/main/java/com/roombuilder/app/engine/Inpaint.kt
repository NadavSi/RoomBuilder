package com.roombuilder.app.engine

import com.roombuilder.app.model.EraseStroke
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fills brushed-out parts of a photo from what's around them, on the phone, with no network.
 * Two passes: a smooth fill that carries the surrounding colours in from every side (a push-pull
 * pyramid), then the fine texture (wood grain, plaster, tile joints) copied from a nearby clean
 * stretch of the same surface, so a plain wall or floor reads as that wall or floor and not as a blur.
 * Works on ARGB pixels; the photo is expected already scaled down to texture size.
 */
object Inpaint {

    /** The pixels the strokes cover, at [scale] texture pixels per photo pixel. */
    fun mask(strokes: List<EraseStroke>, w: Int, h: Int, scale: Float): BooleanArray {
        val m = BooleanArray(w * h)
        for (st in strokes) {
            val r = st.radius * scale
            val pts = st.pts.map { it.x * scale to it.y * scale }
            val segs = if (pts.size == 1) listOf(pts[0] to pts[0]) else pts.zipWithNext()
            for ((a, b) in segs) {
                val x0 = max(0, (min(a.first, b.first) - r).toInt()); val x1 = min(w - 1, (max(a.first, b.first) + r).toInt() + 1)
                val y0 = max(0, (min(a.second, b.second) - r).toInt()); val y1 = min(h - 1, (max(a.second, b.second) + r).toInt() + 1)
                val dx = b.first - a.first; val dy = b.second - a.second
                val len2 = dx * dx + dy * dy
                for (y in y0..y1) for (x in x0..x1) {
                    val t = if (len2 < 1e-6f) 0f else (((x - a.first) * dx + (y - a.second) * dy) / len2).coerceIn(0f, 1f)
                    val ex = x - (a.first + t * dx); val ey = y - (a.second + t * dy)
                    if (ex * ex + ey * ey <= r * r) m[y * w + x] = true
                }
            }
        }
        return m
    }

    /** A copy of [px] (ARGB, [w] × [h]) with the [mask]ed pixels filled in. */
    fun fill(px: IntArray, w: Int, h: Int, mask: BooleanArray): IntArray {
        if (mask.none { it } || mask.all { it }) return px.copyOf()
        val smooth = pushPull(px, w, h, mask)
        val out = px.copyOf()
        // texture: the high frequencies of a clean patch nearby, laid over the smooth fill
        val blurR = max(3, min(w, h) / 120)
        val low = boxBlur(smooth, w, h, blurR)
        for (comp in components(mask, w, h)) {
            val d = sourceOffset(comp, mask, w, h)
            for (i in comp.pixels) {
                val x = i % w; val y = i / w
                var r = smooth[0][i]; var g = smooth[1][i]; var b = smooth[2][i]
                if (d != null) {
                    val j = (y + d.second) * w + (x + d.first)
                    r += smooth[0][j] - low[0][j]; g += smooth[1][j] - low[1][j]; b += smooth[2][j] - low[2][j]
                }
                out[i] = argb(r, g, b)
            }
        }
        return out
    }

    // ---- smooth fill ----

    /** Colour planes (r, g, b as floats) with every hole filled from its surroundings. */
    private fun pushPull(px: IntArray, w: Int, h: Int, mask: BooleanArray): Array<FloatArray> {
        class Level(val w: Int, val h: Int, val c: Array<FloatArray>, val a: FloatArray)
        val c0 = Array(3) { ch -> FloatArray(w * h) { i -> if (mask[i]) 0f else ((px[i] shr (16 - 8 * ch)) and 0xFF).toFloat() } }
        val a0 = FloatArray(w * h) { if (mask[it]) 0f else 1f }
        val levels = arrayListOf(Level(w, h, c0, a0))
        // push: halve until nothing is missing
        while (true) {
            val l = levels.last()
            if (l.a.all { it > 0f } || (l.w == 1 && l.h == 1)) break
            val nw = (l.w + 1) / 2; val nh = (l.h + 1) / 2
            val c = Array(3) { FloatArray(nw * nh) }; val a = FloatArray(nw * nh)
            for (y in 0 until nh) for (x in 0 until nw) {
                var sa = 0f; val sc = FloatArray(3)
                for (dy in 0..1) for (dx in 0..1) {
                    val sx = 2 * x + dx; val sy = 2 * y + dy
                    if (sx >= l.w || sy >= l.h) continue
                    val k = sy * l.w + sx; val wt = l.a[k]
                    sa += wt; for (ch in 0..2) sc[ch] += wt * l.c[ch][k]
                }
                val o = y * nw + x
                if (sa > 0f) for (ch in 0..2) c[ch][o] = sc[ch] / sa
                a[o] = min(1f, sa)
            }
            levels += Level(nw, nh, c, a)
        }
        // pull: fill each level's gaps from the one above it, bilinearly
        for (li in levels.size - 2 downTo 0) {
            val l = levels[li]; val up = levels[li + 1]
            for (y in 0 until l.h) for (x in 0 until l.w) {
                val k = y * l.w + x
                val wt = l.a[k]
                if (wt >= 1f) continue
                val fx = ((x - 0.5f) / 2f).coerceIn(0f, (up.w - 1).toFloat()); val fy = ((y - 0.5f) / 2f).coerceIn(0f, (up.h - 1).toFloat())
                val x0 = fx.toInt(); val y0 = fy.toInt()
                val x1 = min(x0 + 1, up.w - 1); val y1 = min(y0 + 1, up.h - 1)
                val tx = fx - x0; val ty = fy - y0
                for (ch in 0..2) {
                    val u = up.c[ch]
                    val v = (u[y0 * up.w + x0] * (1 - tx) + u[y0 * up.w + x1] * tx) * (1 - ty) +
                        (u[y1 * up.w + x0] * (1 - tx) + u[y1 * up.w + x1] * tx) * ty
                    l.c[ch][k] = wt * l.c[ch][k] + (1 - wt) * v
                }
                l.a[k] = 1f
            }
        }
        return levels[0].c
    }

    // ---- texture ----

    private class Component(val pixels: IntArray, val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    private fun components(mask: BooleanArray, w: Int, h: Int): List<Component> {
        val seen = BooleanArray(w * h)
        val out = ArrayList<Component>()
        val stack = IntArray(w * h)
        for (s in mask.indices) {
            if (!mask[s] || seen[s]) continue
            var top = 0; stack[top++] = s; seen[s] = true
            val list = ArrayList<Int>()
            var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
            while (top > 0) {
                val i = stack[--top]; list += i
                val x = i % w; val y = i / w
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                if (x > 0) push(i - 1, mask, seen, stack, top)?.let { top = it }
                if (x < w - 1) push(i + 1, mask, seen, stack, top)?.let { top = it }
                if (y > 0) push(i - w, mask, seen, stack, top)?.let { top = it }
                if (y < h - 1) push(i + w, mask, seen, stack, top)?.let { top = it }
            }
            out += Component(list.toIntArray(), x0, y0, x1, y1)
        }
        return out
    }

    private fun push(j: Int, mask: BooleanArray, seen: BooleanArray, stack: IntArray, top: Int): Int? {
        if (!mask[j] || seen[j]) return null
        seen[j] = true; stack[top] = j; return top + 1
    }

    /**
     * The nearest shift that lands the whole hole on clean pixels inside the photo, trying sideways
     * first (walls and floors run sideways), then up and down, then diagonally. Null if none fits.
     */
    private fun sourceOffset(c: Component, mask: BooleanArray, w: Int, h: Int): Pair<Int, Int>? {
        val bw = c.x1 - c.x0 + 1; val bh = c.y1 - c.y0 + 1
        val dirs = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to 1, 1 to -1, -1 to -1)
        val step = max(1, max(bw, bh) / 8)
        val sample = max(1, c.pixels.size / 4000) // checking every pixel of a big hole is slow
        var best: Pair<Int, Int>? = null; var bestLen = Int.MAX_VALUE
        for ((ux, uy) in dirs) {
            var k = 1
            while (true) {
                val dx = ux * (if (ux != 0) bw + 2 + (k - 1) * step else 0)
                val dy = uy * (if (uy != 0) bh + 2 + (k - 1) * step else 0)
                val len = abs(dx) + abs(dy)
                if (len >= bestLen) break
                if (c.x0 + dx < 0 || c.x1 + dx >= w || c.y0 + dy < 0 || c.y1 + dy >= h) break
                var clean = true
                var n = 0
                while (n < c.pixels.size) {
                    val i = c.pixels[n]
                    if (mask[i + dy * w + dx]) { clean = false; break }
                    n += sample
                }
                if (clean) { best = dx to dy; bestLen = len; break }
                k++
                if (k > 24) break
            }
        }
        return best
    }

    private fun boxBlur(c: Array<FloatArray>, w: Int, h: Int, r: Int): Array<FloatArray> = Array(3) { ch ->
        val src = c[ch]
        val tmp = FloatArray(w * h)
        for (y in 0 until h) {
            var s = 0f; var n = 0
            for (x in -r..r) if (x in 0 until w) { s += src[y * w + x]; n++ }
            for (x in 0 until w) {
                tmp[y * w + x] = s / n
                val out = x - r; val inn = x + r + 1
                if (out >= 0) { s -= src[y * w + out]; n-- }
                if (inn < w) { s += src[y * w + inn]; n++ }
            }
        }
        val dst = FloatArray(w * h)
        for (x in 0 until w) {
            var s = 0f; var n = 0
            for (y in -r..r) if (y in 0 until h) { s += tmp[y * w + x]; n++ }
            for (y in 0 until h) {
                dst[y * w + x] = s / n
                val out = y - r; val inn = y + r + 1
                if (out >= 0) { s -= tmp[out * w + x]; n-- }
                if (inn < h) { s += tmp[inn * w + x]; n++ }
            }
        }
        dst
    }

    private fun argb(r: Float, g: Float, b: Float): Int =
        (0xFF shl 24) or (r.roundToInt().coerceIn(0, 255) shl 16) or (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
}
