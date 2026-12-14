package com.roombuilder.app.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Grows a surface's texture (a floor, a wall) out from the part a photo shows to cover all of it.
 * The texture is already square-on (rectified), so floorboards run straight and the same size
 * everywhere, and copying blocks of it carries them on. Blocks are laid from the photographed part
 * outward; each is the patch of real photo that best matches what's already around it (and, where
 * it can, the continuation of its neighbour's patch, so boards and joints line up). Block edges and
 * the join with the photo are blended.
 */
object SurfaceSynth {

    /**
     * [px] ARGB, [w] × [h]; [valid] marks texels the photo really shows. Returns every texel filled.
     * With nothing valid it's all [fallback]; with too little to copy from, a smooth fill.
     */
    fun fill(px: IntArray, w: Int, h: Int, valid: BooleanArray, fallback: Int, seed: Long = 7): IntArray {
        val nValid = valid.count { it }
        if (nValid == w * h) return px.copyOf()
        if (nValid == 0) return IntArray(w * h) { fallback }
        val b = (min(w, h) / 6).coerceIn(12, 56)
        val o = max(3, b / 4)
        val step = b - o
        if (w < b || h < b) return Inpaint.fill(px, w, h, BooleanArray(w * h) { !valid[it] })

        // count of invalid texels in any rectangle, in O(1)
        val sat = IntArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                if (!valid[y * w + x]) row++
                sat[(y + 1) * (w + 1) + x + 1] = sat[y * (w + 1) + x + 1] + row
            }
        }
        fun invalidIn(x: Int, y: Int, bw: Int, bh: Int) =
            sat[(y + bh) * (w + 1) + x + bw] - sat[y * (w + 1) + x + bw] - sat[(y + bh) * (w + 1) + x] + sat[y * (w + 1) + x]
        fun clean(x: Int, y: Int) = x >= 0 && y >= 0 && x + b <= w && y + b <= h && invalidIn(x, y, b, b) == 0

        val stride = max(2, b / 6)
        val candidates = ArrayList<Int>()
        var y0 = 0
        while (y0 + b <= h) { var x0 = 0; while (x0 + b <= w) { if (clean(x0, y0)) candidates += y0 * w + x0; x0 += stride }; y0 += stride }
        if (candidates.size < 3) return Inpaint.fill(px, w, h, BooleanArray(w * h) { !valid[it] })

        val toValid = distance(valid, w, h)          // how far each texel is from the photo
        val toInvalid = distance(BooleanArray(w * h) { !valid[it] }, w, h)
        val feather = max(4f, o.toFloat())

        val out = px.copyOf()
        val known = valid.copyOf()
        val feathered = BooleanArray(w * h)
        fun starts(n: Int): IntArray { val s = ArrayList<Int>(); var p = 0; while (p + b < n) { s += p; p += step }; s += n - b; return s.distinct().toIntArray() }
        val xs = starts(w); val ys = starts(h)
        val blocks = ArrayList<Triple<Int, Int, Float>>()
        for ((yi, by) in ys.withIndex()) for ((xi, bx) in xs.withIndex()) {
            if (invalidIn(bx, by, b, b) == 0) continue
            var d = Float.MAX_VALUE
            for (yy in by until by + b step 4) for (xx in bx until bx + b step 4) d = min(d, toValid[yy * w + xx])
            blocks += Triple(yi * xs.size + xi, by * w + bx, d)
        }
        blocks.sortBy { it.third }
        val placed = IntArray(xs.size * ys.size) { -1 }
        val rnd = Random(seed)

        for ((gi, at, _) in blocks) {
            val bx = at % w; val by = at / w
            val gx = gi % xs.size; val gy = gi / xs.size
            // the neighbours' patches carried on, then random ones
            val tries = ArrayList<Int>(140)
            for ((dx, dy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
                val nx = gx + dx; val ny = gy + dy
                if (nx !in xs.indices || ny !in ys.indices) continue
                val p = placed[ny * xs.size + nx]
                if (p < 0) continue
                val cx = p % w + (bx - xs[nx]); val cy = p / w + (by - ys[ny])
                if (clean(cx, cy)) tries += cy * w + cx
            }
            val coherent = tries.size
            repeat(min(120, candidates.size)) { tries += candidates[rnd.nextInt(candidates.size)] }
            var best = tries[0]; var bestCost = Double.MAX_VALUE
            for ((k, c) in tries.withIndex()) {
                val cx = c % w; val cy = c / w
                var cost = 0.0; var n = 0
                for (yy in 0 until b step 2) for (xx in 0 until b step 2) {
                    val p = (by + yy) * w + bx + xx
                    if (!known[p]) continue
                    cost += diff(out[p], px[(cy + yy) * w + cx + xx]); n++
                }
                // a small pull toward carrying on a neighbour, so a near tie keeps boards continuous
                val score = (if (n == 0) 0.0 else cost / n) * (if (k < coherent) 0.85 else 1.0)
                if (score < bestCost) { bestCost = score; best = c }
            }
            placed[gi] = best
            val cx = best % w; val cy = best / w
            for (yy in 0 until b) for (xx in 0 until b) {
                val p = (by + yy) * w + bx + xx
                val v = px[(cy + yy) * w + cx + xx]
                if (valid[p]) {
                    // ease from the copied patch into the photo across the join
                    val d = toInvalid[p]
                    if (d < feather && !feathered[p]) { out[p] = lerp(v, out[p], d / feather); feathered[p] = true }
                    continue
                }
                if (known[p]) {
                    val edge = min(min(xx, yy), min(b - 1 - xx, b - 1 - yy)).toFloat()
                    out[p] = lerp(out[p], v, (edge / o).coerceIn(0f, 1f))
                } else { out[p] = v; known[p] = true }
            }
        }
        return out
    }

    /** Chamfer distance (≈ pixels) from each texel to the nearest true one in [src]. */
    fun distance(src: BooleanArray, w: Int, h: Int): FloatArray {
        val big = 1e9f
        val d = FloatArray(w * h) { if (src[it]) 0f else big }
        val a = 1f; val c = 1.4142f
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; var v = d[i]
            if (x > 0) v = min(v, d[i - 1] + a)
            if (y > 0) {
                v = min(v, d[i - w] + a)
                if (x > 0) v = min(v, d[i - w - 1] + c)
                if (x < w - 1) v = min(v, d[i - w + 1] + c)
            }
            d[i] = v
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x; var v = d[i]
            if (x < w - 1) v = min(v, d[i + 1] + a)
            if (y < h - 1) {
                v = min(v, d[i + w] + a)
                if (x < w - 1) v = min(v, d[i + w + 1] + c)
                if (x > 0) v = min(v, d[i + w - 1] + c)
            }
            d[i] = v
        }
        return d
    }

    private fun diff(p: Int, q: Int): Double {
        val r = ((p shr 16) and 0xFF) - ((q shr 16) and 0xFF)
        val g = ((p shr 8) and 0xFF) - ((q shr 8) and 0xFF)
        val b = (p and 0xFF) - (q and 0xFF)
        return (r * r + g * g + b * b).toDouble()
    }

    /** [a] → [b] by [t] in 0..1. */
    private fun lerp(a: Int, b: Int, t: Float): Int {
        val u = 1 - t
        val r = (((a shr 16) and 0xFF) * u + ((b shr 16) and 0xFF) * t).toInt()
        val g = (((a shr 8) and 0xFF) * u + ((b shr 8) and 0xFF) * t).toInt()
        val bl = ((a and 0xFF) * u + (b and 0xFF) * t).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }
}
