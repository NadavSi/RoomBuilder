package com.roombuilder.app.export

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.roombuilder.app.engine.CutPlan
import com.roombuilder.app.engine.SheetLayout
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.mm
import com.roombuilder.app.model.Units
import com.roombuilder.app.model.len
import com.roombuilder.app.render.Blueprint
import com.roombuilder.app.render.Scene
import com.roombuilder.app.render.View3D
import com.roombuilder.app.render.placed
import android.graphics.RectF
import java.io.File

object Exporter {

    fun shareText(context: Context, p: Project, cut: CutPlan?) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, p.plan?.title ?: p.name)
            putExtra(Intent.EXTRA_TEXT, asText(p, cut))
        }
        context.startActivity(Intent.createChooser(send, "Share cut list"))
    }

    fun sharePdf(context: Context, p: Project, cut: CutPlan?) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safe = (p.plan?.title ?: p.name).replace(Regex("[^A-Za-z0-9 _.-]"), "").trim().ifEmpty { "Build plan" }
        val file = File(dir, "$safe.pdf")
        writePdf(p, cut, file)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share PDF"))
    }

    fun asText(p: Project, cut: CutPlan?): String = buildString {
        val plan = p.plan ?: run { append(p.name); return@buildString }
        appendLine(plan.title)
        appendLine(plan.summary)
        appendLine("Overall: ${Units.dims(plan.widthMm, plan.heightMm, plan.depthMm)} (W × H × D)")
        appendLine()
        if (p.measurements.isNotEmpty()) {
            appendLine("ROOM MEASUREMENTS")
            p.measurements.forEach { appendLine("• ${it.label}: ${it.mm.len()}") }
            appendLine()
        }
        appendLine("CUT LIST (length × width × thickness, ${Units.unit.label})")
        plan.parts.forEachIndexed { i, pt ->
            append("P${i + 1}  ${pt.qty}× ${pt.name}: ${Units.num(pt.lengthMm)} × ${Units.num(pt.widthMm)} × ${Units.num(pt.thicknessMm)} ${pt.material}")
            if (pt.notes.isNotBlank()) append(" — ${pt.notes}")
            appendLine()
        }
        cut?.let { c ->
            appendLine()
            appendLine("MATERIALS TO BUY")
            c.sheetCounts.forEach { (k, n) -> appendLine("• $n sheet(s) $k") }
            c.barCounts.forEach { (k, n) -> appendLine("• $n length(s) $k") }
            c.problems.forEach { appendLine("! $it") }
        }
        appendLine()
        appendLine("HARDWARE")
        plan.hardware.forEach { appendLine("• ${it.qty}× ${it.name}${if (it.spec.isNotBlank()) " (${it.spec})" else ""}") }
        appendLine()
        appendLine("STEPS")
        plan.steps.forEachIndexed { i, s -> appendLine("${i + 1}. $s") }
        if (plan.warnings.isNotEmpty()) {
            appendLine()
            appendLine("WARNINGS")
            plan.warnings.forEach { appendLine("! $it") }
        }
    }

    // ---------------- PDF ----------------

    private const val PAGE_W = 595 // A4 in points
    private const val PAGE_H = 842
    private const val M = 40f

    private class Writer(val doc: PdfDocument) {
        var page: PdfDocument.Page? = null
        var y = M
        var n = 0
        val canvas: Canvas get() = page!!.canvas
        val body = Paint().apply { textSize = 10f; color = Color.BLACK; isAntiAlias = true }
        val bold = Paint(body).apply { typeface = Typeface.DEFAULT_BOLD }
        val h1 = Paint(bold).apply { textSize = 18f }
        val h2 = Paint(bold).apply { textSize = 13f }

        fun newPage() {
            page?.let { doc.finishPage(it) }
            n++
            page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, n).create())
            y = M
        }

        fun ensure(h: Float) { if (page == null || y + h > PAGE_H - M) newPage() }

        fun text(s: String, p: Paint = body, indent: Float = 0f) {
            val maxW = PAGE_W - 2 * M - indent
            var rest = s
            while (rest.isNotEmpty()) {
                var count = p.breakText(rest, true, maxW, null)
                if (count < rest.length) {
                    val sp = rest.lastIndexOf(' ', count)
                    if (sp > 0) count = sp + 1
                }
                ensure(p.textSize * 1.4f)
                y += p.textSize
                canvas.drawText(rest.substring(0, count).trimEnd(), M + indent, y, p)
                y += p.textSize * 0.4f
                rest = rest.substring(count)
            }
        }

        fun gap(h: Float = 8f) { y += h }

        fun finish() { page?.let { doc.finishPage(it) }; page = null }
    }

    fun writePdf(p: Project, cut: CutPlan?, out: File) {
        val doc = PdfDocument()
        val w = Writer(doc)
        val plan = p.plan
        w.newPage()
        w.text(plan?.title ?: p.name, w.h1)
        if (plan != null) {
            w.text(plan.summary)
            w.text("Overall: ${Units.dims(plan.widthMm, plan.heightMm, plan.depthMm)} (W × H × D)", w.bold)
            if (p.idea.isNotBlank()) w.text("Idea: ${p.idea}")
            w.gap()
        }
        if (p.measurements.isNotEmpty()) {
            w.text("Room measurements", w.h2)
            p.measurements.forEach { w.text("${it.label}: ${it.mm.len()}", indent = 8f) }
            w.gap()
        }
        if (plan == null) { w.finish(); out.outputStream().use { doc.writeTo(it) }; doc.close(); return }

        // drawings first: the blueprint, then the 3D view, on their own page
        if (plan.placed().isNotEmpty()) {
            w.newPage()
            val c = w.canvas
            val bpH = 470f
            Blueprint.draw(c, plan, RectF(M, M, PAGE_W - M, M + bpH), Blueprint.PAPER, 0.85f)
            val r3 = RectF(M, M + bpH + 16f, PAGE_W - M, PAGE_H - M)
            Scene.draw(c, plan, View3D(), r3, stroke = 0.7f)
            w.newPage()
        }

        plan.warnings.takeIf { it.isNotEmpty() }?.let {
            w.text("Warnings", w.h2)
            it.forEach { s -> w.text("! $s", indent = 8f) }
            w.gap()
        }

        w.text("Cut list (${Units.unit.label})", w.h2)
        plan.parts.forEachIndexed { i, pt ->
            w.text("P${i + 1}   ${pt.qty} × ${pt.name}   ${Units.num(pt.lengthMm)} × ${Units.num(pt.widthMm)} × ${Units.num(pt.thicknessMm)}   ${pt.material}" +
                if (pt.stock == Stock.TIMBER) " (timber)" else "", w.bold, 8f)
            if (pt.notes.isNotBlank()) w.text(pt.notes, indent = 24f)
        }
        w.gap()

        cut?.let { c ->
            w.text("Materials to buy", w.h2)
            c.sheetCounts.forEach { (k, n) -> w.text("$n × sheet $k", indent = 8f) }
            c.barCounts.forEach { (k, n) -> w.text("$n × length $k", indent = 8f) }
            c.problems.forEach { w.text("! $it", indent = 8f) }
            w.gap()
        }

        w.text("Hardware", w.h2)
        plan.hardware.forEach { w.text("${it.qty} × ${it.name}${if (it.spec.isNotBlank()) " – ${it.spec}" else ""}", indent = 8f) }
        w.gap()

        w.text("Steps", w.h2)
        plan.steps.forEachIndexed { i, s -> w.text("${i + 1}. $s", indent = 8f) }

        // Sheet diagrams, two per page
        cut?.sheets?.forEachIndexed { i, sh ->
            val boxH = 300f
            w.ensure(boxH + 40f)
            w.gap(12f)
            w.text("Sheet ${i + 1}: ${sh.thicknessMm.mm()} mm ${sh.material}  (${Units.dims(sh.sheetLengthMm, sh.sheetWidthMm)}, " +
                "${(sh.efficiency * 100).toInt()}% used)", w.h2)
            drawSheet(w.canvas, sh, M, w.y + 6f, PAGE_W - 2 * M, boxH - 20f)
            w.y += boxH
        }

        cut?.bars?.takeIf { it.isNotEmpty() }?.let { bars ->
            w.gap(12f)
            w.text("Timber cutting plan", w.h2)
            bars.forEachIndexed { i, b ->
                w.text("Length ${i + 1} (${b.material}, ${b.stockLengthMm.len()}): " +
                    b.cuts.joinToString(" | ") { "P${it.partIndex + 1} ${it.lengthMm.len()}" } +
                    "  → offcut ${b.offcutMm.coerceAtLeast(0.0).len()}", indent = 8f)
            }
        }

        w.finish()
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    private fun drawSheet(c: Canvas, sh: SheetLayout, x0: Float, y0: Float, maxW: Float, maxH: Float) {
        val scale = minOf(maxW / sh.sheetLengthMm.toFloat(), maxH / sh.sheetWidthMm.toFloat())
        val sw = sh.sheetLengthMm.toFloat() * scale
        val shh = sh.sheetWidthMm.toFloat() * scale
        val outline = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.DKGRAY }
        val waste = Paint().apply { style = Paint.Style.FILL; color = Color.rgb(235, 235, 235) }
        val fill = Paint().apply { style = Paint.Style.FILL; color = Color.rgb(242, 222, 186) }
        val label = Paint().apply { textSize = 8f; isAntiAlias = true; color = Color.BLACK }
        c.drawRect(x0, y0, x0 + sw, y0 + shh, waste)
        c.drawRect(x0, y0, x0 + sw, y0 + shh, outline)
        sh.placements.forEach { pl ->
            val l = x0 + pl.x.toFloat() * scale; val t = y0 + pl.y.toFloat() * scale
            val r = l + pl.length.toFloat() * scale; val b = t + pl.width.toFloat() * scale
            c.drawRect(l, t, r, b, fill)
            c.drawRect(l, t, r, b, outline)
            val txt = "P${pl.partIndex + 1} ${Units.num(pl.length)}×${Units.num(pl.width)}"
            if (label.measureText(txt) < r - l - 4 && b - t > 10) c.drawText(txt, l + 3, t + 10, label)
            else if (r - l > 14 && b - t > 10) c.drawText("P${pl.partIndex + 1}", l + 2, t + 10, label)
        }
    }
}
