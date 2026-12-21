package com.roombuilder.app.export

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.roombuilder.app.engine.CutPlan
import com.roombuilder.app.engine.SheetLayout
import com.roombuilder.app.engine.TimberBar
import com.roombuilder.app.model.LengthUnit
import com.roombuilder.app.model.MaterialSettings
import com.roombuilder.app.model.Project
import com.roombuilder.app.model.Stock
import com.roombuilder.app.model.Units
import com.roombuilder.app.model.mm
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** The language the materials list is printed in. */
enum class PrintLang(val label: String) {
    EN("English"), HE("עברית");

    companion object {
        /** Hebrew on a phone set to Hebrew, else English. */
        val forDevice: PrintLang
            get() = if (Locale.getDefault().language in setOf("iw", "he")) HE else EN
    }
}

/**
 * The materials list on paper: what wood and hardware to buy and every part to cut, as tables, then a drawing
 * of the cuts on each sheet and timber length. In English or in Hebrew (right to left).
 */
object MaterialsPrint {

    /** Opens the phone's print dialog (which can also save a PDF). [context] must be an Activity. */
    fun print(context: Context, p: Project, cut: CutPlan?, materials: MaterialSettings?, lang: PrintLang,
              claude: (String) -> String? = { null }, withSteps: Boolean = true) {
        val file = write(context, p, cut, materials, lang, claude, withSteps)
        val name = file.nameWithoutExtension
        val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        pm.print(name, object : PrintDocumentAdapter() {
            override fun onLayout(
                old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal,
                cb: LayoutResultCallback, extras: Bundle?,
            ) {
                if (cancel.isCanceled) { cb.onLayoutCancelled(); return }
                cb.onLayoutFinished(
                    PrintDocumentInfo.Builder(file.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true,
                )
            }

            override fun onWrite(pages: Array<out PageRange>, dest: ParcelFileDescriptor, cancel: CancellationSignal, cb: WriteResultCallback) {
                try {
                    FileInputStream(file).use { i -> FileOutputStream(dest.fileDescriptor).use { i.copyTo(it) } }
                    if (cancel.isCanceled) cb.onWriteCancelled() else cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    cb.onWriteFailed(e.message)
                }
            }
        }, PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
    }

    /** Shares the same pages as a PDF file. */
    fun share(context: Context, p: Project, cut: CutPlan?, materials: MaterialSettings?, lang: PrintLang,
              claude: (String) -> String? = { null }, withSteps: Boolean = true) {
        val file = write(context, p, cut, materials, lang, claude, withSteps)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, if (lang == PrintLang.HE) "שיתוף PDF" else "Share PDF"))
    }

    private fun write(context: Context, p: Project, cut: CutPlan?, materials: MaterialSettings?, lang: PrintLang,
              claude: (String) -> String? = { null }, withSteps: Boolean = true): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val base = (p.plan?.title ?: p.name).replace(Regex("[^\\p{L}\\p{N} _.-]"), "").trim().ifEmpty { "Build" }
        val file = File(dir, "$base - ${Txt.of(lang).fileSuffix}.pdf")
        writePdf(p, cut, materials, lang, file, claude, withSteps)
        return file
    }

    fun writePdf(p: Project, cut: CutPlan?, materials: MaterialSettings?, lang: PrintLang, out: File, claude: (String) -> String? = { null },
                 withSteps: Boolean = true) {
        val doc = PdfDocument()
        var page: PdfDocument.Page? = null
        var n = 0
        render(p, cut, materials, lang, object : Pages {
            override fun begin(): Canvas {
                n++
                return doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W.toInt(), PAGE_H.toInt(), n).create()).also { page = it }.canvas
            }
            override fun end() { page?.let { doc.finishPage(it) }; page = null }
        }, claude, withSteps)
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    /** Where pages are drawn: a PDF, or bitmaps in tests. */
    interface Pages {
        fun begin(): Canvas
        fun end()
    }

    const val PAGE_W = 595f // A4 in points
    const val PAGE_H = 842f
    private const val M = 36f
    // Private-use marks around a left-to-right piece of Hebrew text; never printed.
    private const val LTR_OPEN = '\uE000'
    private const val LTR_CLOSE = '\uE001'
    private val LTR_PIECE = Regex("\uE000([^\uE001]*)\uE001")
    private fun hasHebrew(s: String) = s.any { it in '\u0590'..'\u05FF' }

    /** A word of a mixed Hebrew line: its left edge from the line's start, and which way its letters run. */
    data class Placed(val text: String, val x: Float, val rtl: Boolean)

    /**
     * Lines of Hebrew text with left-to-right pieces (marked by [LTR_OPEN]/[LTR_CLOSE]) in it, wrapped to [w]:
     * words go right to left, and each marked piece is one word, kept in its own left-to-right order.
     */
    internal fun placeWords(s: String, p: Paint, w: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): List<List<Placed>> {
        class Word(val text: String, val spaceBefore: Boolean, val w: Float, val rtl: Boolean)
        val words = mutableListOf<Word>()
        var space = false
        fun add(t: String, rtl: Boolean) { words += Word(t, space, p.measureText(t), rtl); space = false }
        fun hebrewWord(t: String) {
            if (hasHebrew(t) && LATIN_RUN.containsMatchIn(t)) {
                // a number glued to Hebrew ("ב־50.2°", "ל־87.1"): each part in its own direction, still touching
                var at = 0
                LATIN_RUN.findAll(t).forEach { m ->
                    if (m.range.first > at) add(t.substring(at, m.range.first), true)
                    add(m.value, false)
                    at = m.range.last + 1
                }
                if (at < t.length) add(t.substring(at), true)
                return
            }
            if (hasHebrew(t) || t.none { it.isLetterOrDigit() }) { add(t, true); return }
            // a number or a Latin word among Hebrew: its brackets and punctuation belong to the Hebrew around it
            val lead = t.takeWhile { it in "([{" }
            val trail = t.drop(lead.length).takeLastWhile { it in ".,;:!?)]}" }
            if (lead.isNotEmpty()) add(lead, true)
            add(t.substring(lead.length, t.length - trail.length), false)
            if (trail.isNotEmpty()) add(trail, true)
        }
        fun hebrew(seg: String) {
            val buf = StringBuilder()
            fun flush() { if (buf.isNotEmpty()) { hebrewWord(buf.toString()); buf.clear() } }
            seg.forEach { ch -> if (ch.isWhitespace()) { flush(); space = true } else buf.append(ch) }
            flush()
        }
        fun leftToRight(seg: String) {
            if (seg.firstOrNull()?.isWhitespace() == true) space = true
            val tr = seg.trim()
            if (tr.isNotEmpty()) add(tr, false)
            if (seg.lastOrNull()?.isWhitespace() == true) space = true
        }
        var last = 0
        LTR_PIECE.findAll(s).forEach { m -> hebrew(s.substring(last, m.range.first)); leftToRight(m.groupValues[1]); last = m.range.last + 1 }
        hebrew(s.substring(last))

        val spaceW = p.measureText(" ")
        val lines = mutableListOf<MutableList<Word>>()
        var lineW = 0f
        words.forEach { wd ->
            val add = wd.w + if (wd.spaceBefore) spaceW else 0f
            if (lines.isEmpty() || lineW + add > w) { lines += mutableListOf(wd); lineW = wd.w } else { lines.last() += wd; lineW += add }
        }
        return lines.map { ln ->
            fun gap(i: Int) = if (i > 0 && ln[i].spaceBefore) spaceW else 0f
            val total = ln.indices.sumOf { (ln[it].w + gap(it)).toDouble() }.toFloat()
            var right = when (align) {
                Layout.Alignment.ALIGN_CENTER -> (w + total) / 2
                Layout.Alignment.ALIGN_OPPOSITE -> total
                else -> w
            }
            val out = mutableListOf<Placed>()
            var i = 0
            while (i < ln.size) {
                // left-to-right words side by side ("Blum Clip Top", "180 × 60") read left to right, as one
                var j = i
                if (!ln[i].rtl) while (true) {
                    j += when {
                        j + 1 < ln.size && !ln[j + 1].rtl -> 1
                        j + 2 < ln.size && ln[j + 1].text in JOINERS && !ln[j + 2].rtl -> 2
                        else -> break
                    }
                }
                right -= gap(i)
                val runW = (i..j).sumOf { (ln[it].w + if (it > i) gap(it) else 0f).toDouble() }.toFloat()
                var x = right - runW
                for (k in i..j) {
                    if (k > i) x += gap(k)
                    out += Placed(ln[k].text, x, ln[k].rtl && i == j)
                    x += ln[k].w
                }
                right -= runW
                i = j + 1
            }
            out
        }
    }

    /** A number or Latin word inside a Hebrew word: 50.2°, 4×40, 72%. */
    private val LATIN_RUN = Regex("""[\p{IsLatin}\d](?:[\p{IsLatin}\d.,×/°%-]*[\p{IsLatin}\d°%])?""")

    /** Signs that join two numbers into one size: 45 × 70, 4 + 2. */
    private val JOINERS = setOf("×", "x", "+", "/")

    /** The plan's own words that have no Hebrew on the phone: what Claude is asked to translate for a Hebrew list. */
    fun untranslated(p: Project, cut: CutPlan?, withSteps: Boolean = true): List<String> {
        val plan = p.plan ?: return emptyList()
        val out = linkedSetOf<String>()
        fun wood(name: String) { if (HebrewText.wood(name) == null) out += name.trim() }
        fun words(s: String) { if (s.isNotBlank() && HebrewText.text(s) == null) out += s.trim() }
        plan.parts.forEach { pt ->
            if (HebrewNames.part(pt.name) == null) out += pt.name.trim()
            words(pt.notes)
            wood(pt.material)
        }
        plan.hardware.forEach { words(it.name); words(it.spec) }
        if (withSteps) plan.steps.forEach { words(it) }
        cut?.sheets?.forEach { wood(it.material) }
        cut?.bars?.forEach { b -> wood(b.material.substringBeforeLast(' ').takeIf { b.material.substringAfterLast(' ').firstOrNull()?.isDigit() == true } ?: b.material) }
        cut?.problems?.forEach { if (HebrewText.problem(it) == null) out += it }
        return out.filter { it.any(Char::isLetter) }
    }

    /** Marks a left-to-right piece of Hebrew text for [placeWords]. */
    internal fun ltrPiece(s: String) = "$LTR_OPEN$s$LTR_CLOSE"

    /** Draws every page onto [pages]. */
    fun render(p: Project, cut: CutPlan?, materials: MaterialSettings?, lang: PrintLang, pages: Pages, claude: (String) -> String? = { null },
               withSteps: Boolean = true) {
        Printer(Txt.of(lang), lang == PrintLang.HE, pages, materials, claude, withSteps).run(p, cut)
    }

    // ---------------------------------------------------------------------------------------------------------

    private class Col(val title: String, val weight: Float, val align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL)

    private class Printer(val t: Txt, val rtl: Boolean, val pages: Pages, val materials: MaterialSettings?, val claude: (String) -> String?,
                          val withSteps: Boolean) {
        var c: Canvas? = null
        var y = M
        var pageNo = 0
        val contentW = PAGE_W - 2 * M

        val body = TextPaint().apply { textSize = 9f; color = Color.BLACK; isAntiAlias = true }
        val small = TextPaint(body).apply { textSize = 7.5f; color = Color.DKGRAY }
        val bold = TextPaint(body).apply { typeface = Typeface.DEFAULT_BOLD }
        val h1 = TextPaint(bold).apply { textSize = 17f }
        val h2 = TextPaint(bold).apply { textSize = 12.5f }
        val line = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.6f; color = Color.rgb(150, 150, 150) }
        val headFill = Paint().apply { style = Paint.Style.FILL; color = Color.rgb(232, 226, 214) }
        val stripe = Paint().apply { style = Paint.Style.FILL; color = Color.rgb(247, 245, 240) }

        val canvas: Canvas get() = c!!

        /** Marks a left-to-right piece (sizes, "P3", a wood's name) of Hebrew text, to be kept whole and in order. */
        fun ltr(s: String): String = if (rtl && s.isNotEmpty()) ltrPiece(s) else s

        /** A part's name in the page's language: in Hebrew, from [HebrewNames] or Claude, else as the plan gives it. */
        fun partName(name: String) = if (rtl) HebrewNames.part(name) ?: claude(name) ?: ltr(name) else name

        /** A note, hardware name or spec in the page's language; English if no Hebrew is known for it. */
        fun words(s: String) = if (rtl && s.isNotBlank()) HebrewText.text(s) ?: claude(s) ?: ltr(s) else s

        /** A wood's name in the page's language. */
        fun wood(name: String) = if (rtl) HebrewText.wood(name) ?: claude(name) ?: ltr(name) else name

        /** "18 mm Plywood", or in Hebrew "דיקט 18 מ״מ". */
        fun sheetWood(thick: Double, name: String) =
            if (rtl) "${wood(name)} ${ltr(thick.mm())} ${t.unit(LengthUnit.MM)}" else "${thick.mm()} mm $name"

        /** A timber's material, "Pine timber 70×45": the wood's name, then its section. */
        fun timberWood(material: String): String {
            if (!rtl) return material
            val section = material.substringAfterLast(' ')
            return if (section.firstOrNull()?.isDigit() == true) "${wood(material.substringBeforeLast(' '))} ${ltr(section)}" else wood(material)
        }

        fun u(mm: Double) = Units.num(mm)
        fun dims(vararg mm: Double) = ltr(mm.joinToString(" × ") { u(it) })
        fun withUnit(mm: Double) = "${ltr(u(mm))} ${t.unit(Units.unit)}"

        fun newPage() {
            c?.let { footer(); pages.end() }
            pageNo++
            c = pages.begin()
            canvas.drawColor(Color.WHITE)
            y = M
        }

        fun footer() {
            val s = "${t.page} $pageNo"
            block(s, small, contentW, Layout.Alignment.ALIGN_CENTER).draw(M, PAGE_H - M + 10f)
        }

        fun ensure(h: Float) { if (c == null || y + h > PAGE_H - M) newPage() }

        /** Laid-out text: its height, and how to draw it with its top-left corner at (x, y). */
        class Block(val height: Float, val draw: (Float, Float) -> Unit)

        /**
         * Lays out [s] in [w]. English goes straight to a StaticLayout. In Hebrew, bidi isn't trusted with mixed text:
         * numbers joined by signs ("180 × 60") come out reversed under some bidi engines, whatever marks are added.
         * So text with no Hebrew is laid out left to right and set against the right edge, and text mixing the two
         * is placed word by word from the right, each left-to-right piece drawn whole.
         */
        fun block(s: String, p: TextPaint, w: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): Block {
            if (!rtl) return static(s, p, w, align, false)
            val plain = s.replace(LTR_OPEN.toString(), "").replace(LTR_CLOSE.toString(), "")
            return when {
                !hasHebrew(plain) -> static(plain, p, w, if (align == Layout.Alignment.ALIGN_NORMAL) Layout.Alignment.ALIGN_OPPOSITE else align, false)
                else -> mixed(s, p, w, align)
            }
        }

        fun static(s: String, p: TextPaint, w: Float, align: Layout.Alignment, rtlDir: Boolean): Block {
            val l = StaticLayout.Builder.obtain(s, 0, s.length, p, w.toInt().coerceAtLeast(1))
                .setAlignment(align)
                .setTextDirection(if (rtlDir) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                .setIncludePad(false)
                .build()
            return Block(l.height.toFloat()) { x, top -> canvas.save(); canvas.translate(x, top); l.draw(canvas); canvas.restore() }
        }

        /** Hebrew with left-to-right pieces in it, set right to left a word at a time and wrapped to [w]. */
        fun mixed(s: String, p: TextPaint, w: Float, align: Layout.Alignment): Block {
            val lines = placeWords(s, p, w, align)
            val lh = p.fontSpacing
            return Block(lines.size * lh) { x, top ->
                lines.forEachIndexed { li, ln ->
                    val base = top + li * lh - p.ascent()
                    // each word in one direction, given outright: no bidi engine gets a say
                    ln.forEach { wd -> canvas.drawTextRun(wd.text, 0, wd.text.length, 0, wd.text.length, x + wd.x, base, wd.rtl, p) }
                }
            }
        }

        fun text(s: String, p: TextPaint = body, gapAfter: Float = 3f) {
            val b = block(s, p, contentW)
            ensure(b.height)
            b.draw(M, y)
            y += b.height + gapAfter
        }

        fun heading(s: String) {
            ensure(60f) // never leave a heading alone at the foot of a page
            y += 8f
            text(s, h2, 5f)
        }

        /** A table; columns run right to left in Hebrew. Its header row is repeated on each new page. */
        fun table(cols: List<Col>, rows: List<List<String>>) {
            val pad = 3f
            val total = cols.sumOf { it.weight.toDouble() }.toFloat()
            val widths = cols.map { it.weight / total * contentW }
            // x of each column's left edge
            val lefts = if (!rtl) widths.runningFold(M) { a, w -> a + w }.dropLast(1)
            else widths.runningFold(PAGE_W - M) { a, w -> a - w }.drop(1)

            fun row(cells: List<String>, p: TextPaint, fill: Paint?) {
                val ls = cells.mapIndexed { i, s -> block(s, p, widths[i] - 2 * pad, cols[i].align) }
                val h = ls.maxOf { it.height } + 2 * pad
                if (y + h > PAGE_H - M) { newPage(); if (p !== bold) row(cols.map { it.title }, bold, headFill) }
                fill?.let { canvas.drawRect(M, y, PAGE_W - M, y + h, it) }
                ls.forEachIndexed { i, b -> b.draw(lefts[i] + pad, y + pad) }
                lefts.forEachIndexed { i, x -> canvas.drawRect(x, y, x + widths[i], y + h, line) }
                y += h
            }
            ensure(40f)
            row(cols.map { it.title }, bold, headFill)
            rows.forEachIndexed { i, r -> row(r, body, if (i % 2 == 1) stripe else null) }
            y += 4f
        }

        fun run(p: Project, cut: CutPlan?) {
            val plan = p.plan
            newPage()
            text(t.title, small, 1f)
            text(plan?.title ?: p.name, h1, 4f)
            if (plan != null) text("${t.overall}: ${dims(plan.widthMm, plan.heightMm, plan.depthMm)} ${t.unit(Units.unit)} (${t.whd})", bold)
            text("${t.allSizes(t.unit(Units.unit))} · ${DateFormat.getDateInstance(DateFormat.MEDIUM, t.locale).format(Date())}", small, 6f)
            if (plan == null) { footer(); pages.end(); return }

            // ---- what to buy ----
            if (cut != null && (cut.sheets.isNotEmpty() || cut.bars.isNotEmpty())) {
                heading(t.woodToBuy)
                val rows = mutableListOf<List<String>>()
                cut.sheets.groupBy { listOf(it.material, it.thicknessMm, it.sheetLengthMm, it.sheetWidthMm) }.forEach { (_, g) ->
                    val s = g.first()
                    rows += listOf(sheetWood(s.thicknessMm, s.material), t.sheet, "${dims(s.sheetLengthMm, s.sheetWidthMm)} ${t.unit(Units.unit)}", "${g.size}")
                }
                cut.bars.groupBy { it.material to it.stockLengthMm }.forEach { (k, g) ->
                    rows += listOf(timberWood(k.first), t.timber, withUnit(k.second), "${g.size}")
                }
                table(listOf(Col(t.wood, 4f), Col(t.kind, 1.6f), Col(t.size, 2.4f), Col(t.qty, 1f, Layout.Alignment.ALIGN_CENTER)), rows)
                materials?.let { text(t.allowance(withUnit(it.kerfMm), withUnit(it.edgeTrimMm)), small) }
            }
            if (cut != null && cut.problems.isNotEmpty()) {
                heading(t.check)
                cut.problems.forEach { text(if (rtl) (HebrewText.problem(it) ?: claude(it))?.let { he -> "! $he" } ?: ltr("! $it") else "! $it") }
            }

            if (plan.hardware.isNotEmpty()) {
                heading(t.hardware)
                table(
                    listOf(Col(t.item, 4f), Col(t.details, 4f), Col(t.qty, 1f, Layout.Alignment.ALIGN_CENTER)),
                    plan.hardware.map { listOf(words(it.name), words(it.spec), "${it.qty}") },
                )
            }

            // ---- every part ----
            heading("${t.cutList} (${t.unit(Units.unit)})")
            val mid = Layout.Alignment.ALIGN_CENTER
            table(
                listOf(Col("#", 0.7f, mid), Col(t.part, 3.2f), Col(t.qty, 0.9f, mid), Col(t.length, 1.3f, mid), Col(t.width, 1.3f, mid),
                    Col(t.thickness, 1.1f, mid), Col(t.material, 2.4f), Col(t.notes, 3.4f)),
                plan.parts.mapIndexed { i, pt ->
                    listOf(ltr("P${i + 1}"), partName(pt.name), "${pt.qty}", ltr(u(pt.lengthMm)), ltr(u(pt.widthMm)), ltr(u(pt.thicknessMm)),
                        wood(pt.material) + if (pt.stock == Stock.TIMBER) " (${t.timber})" else "", words(pt.notes))
                },
            )
            text("${t.totalPieces}: ${plan.parts.sumOf { it.qty }}", small)

            // ---- how to build it ----
            if (withSteps && plan.steps.isNotEmpty()) {
                heading(t.steps)
                plan.steps.forEachIndexed { i, st -> text("${i + 1}. ${words(st)}", gapAfter = 4f) }
            }

            // ---- drawings ----
            if (cut != null && cut.sheets.isNotEmpty()) {
                newPage()
                text(t.sheetDiagrams, h2, 2f)
                text(t.sheetNote, small, 6f)
                cut.sheets.forEachIndexed { i, sh -> sheet(i + 1, cut.sheets.size, sh) }
            }
            if (cut != null && cut.bars.isNotEmpty()) {
                heading(t.timberDiagrams)
                cut.bars.forEachIndexed { i, b -> bar(i + 1, cut.bars.size, b) }
            }
            footer()
            pages.end()
        }

        fun woodFill(material: String, thickness: Double, stock: Stock): Int {
            val c = materials?.find(material, thickness, stock)?.color ?: 0xFFDDBB8A.toInt()
            // lightened, so labels read and printing doesn't soak the paper
            fun mix(v: Int) = (v + (255 - v) * 0.55f).toInt()
            return Color.rgb(mix(Color.red(c)), mix(Color.green(c)), mix(Color.blue(c)))
        }

        fun sheet(index: Int, count: Int, sh: SheetLayout) {
            val dimBand = 14f
            val maxW = contentW - dimBand
            val scale = maxW / sh.sheetLengthMm.toFloat()
            val w = maxW
            val h = sh.sheetWidthMm.toFloat() * scale
            val title = block(t.sheetTitle(index, count, sheetWood(sh.thicknessMm, sh.material), (sh.efficiency * 100).toInt()), bold, contentW)
            val pieces = sh.placements.groupingBy { it.partIndex }.eachCount().toSortedMap()
            val list = block("${t.onThisSheet}: " + pieces.entries.joinToString(", ") { (i, n) -> ltr(if (n > 1) "P${i + 1} ×$n" else "P${i + 1}") }, small, contentW)
            ensure(title.height + 4f + dimBand + h + list.height + 16f)
            title.draw(M, y); y += title.height + 4f

            // the sheet sits right of (in Hebrew: left of) its height dimension
            val x0 = if (rtl) M else M + dimBand
            val y0 = y + dimBand
            dimensionLines(x0, y0, w, h, u(sh.sheetLengthMm), u(sh.sheetWidthMm))

            val c = canvas
            c.drawRect(x0, y0, x0 + w, y0 + h, Paint().apply { color = Color.rgb(238, 238, 238) })
            hatch(x0, y0, x0 + w, y0 + h)
            val fill = Paint().apply { style = Paint.Style.FILL; color = woodFill(sh.material, sh.thicknessMm, Stock.SHEET) }
            val edge = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.8f; color = Color.rgb(90, 70, 40) }
            val label = TextPaint().apply { textSize = 8f; isAntiAlias = true; color = Color.BLACK; typeface = Typeface.DEFAULT_BOLD }
            val sizeP = TextPaint().apply { textSize = 7f; isAntiAlias = true; color = Color.rgb(50, 50, 50) }
            sh.placements.forEach { pl ->
                val l = x0 + pl.x.toFloat() * scale; val tp = y0 + pl.y.toFloat() * scale
                val r = l + pl.length.toFloat() * scale; val b = tp + pl.width.toFloat() * scale
                c.drawRect(l, tp, r, b, fill)
                c.drawRect(l, tp, r, b, edge)
                centred("P${pl.partIndex + 1}", "${u(pl.length)}×${u(pl.width)}", l, tp, r, b, label, sizeP)
            }
            c.drawRect(x0, y0, x0 + w, y0 + h, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = Color.BLACK })
            y = y0 + h + 4f
            list.draw(M, y); y += list.height + 12f
        }

        /** The sheet's length along the top and its width down the side. */
        fun dimensionLines(x0: Float, y0: Float, w: Float, h: Float, lenText: String, widText: String) {
            val c = canvas
            val p = Paint().apply { strokeWidth = 0.6f; color = Color.DKGRAY; isAntiAlias = true }
            val tp = TextPaint().apply { textSize = 7.5f; isAntiAlias = true; color = Color.BLACK; textAlign = Paint.Align.CENTER }
            val ty = y0 - 7f
            val tw = tp.measureText(lenText) + 6f
            c.drawLine(x0, ty, x0 + w / 2 - tw / 2, ty, p); c.drawLine(x0 + w / 2 + tw / 2, ty, x0 + w, ty, p)
            c.drawLine(x0, y0 - 11f, x0, y0 - 3f, p); c.drawLine(x0 + w, y0 - 11f, x0 + w, y0 - 3f, p)
            c.drawText(lenText, x0 + w / 2, ty + 2.6f, tp)
            val sx = if (rtl) x0 + w + 7f else x0 - 7f
            val th = tp.measureText(widText) + 6f
            c.drawLine(sx, y0, sx, y0 + h / 2 - th / 2, p); c.drawLine(sx, y0 + h / 2 + th / 2, sx, y0 + h, p)
            c.drawLine(sx - 4f, y0, sx + 4f, y0, p); c.drawLine(sx - 4f, y0 + h, sx + 4f, y0 + h, p)
            c.save(); c.rotate(-90f, sx, y0 + h / 2); c.drawText(widText, sx, y0 + h / 2 + 2.6f, tp); c.restore()
        }

        /** Light diagonal lines over offcut and waste. */
        fun hatch(l: Float, t: Float, r: Float, b: Float) {
            val c = canvas
            val p = Paint().apply { strokeWidth = 0.4f; color = Color.rgb(200, 200, 200); isAntiAlias = true }
            c.save(); c.clipRect(l, t, r, b)
            var x = l - (b - t)
            while (x < r) { c.drawLine(x, b, x + (b - t), t, p); x += 6f }
            c.restore()
        }

        /** A piece's number and size in its middle, as much as fits. */
        fun centred(name: String, size: String, l: Float, t: Float, r: Float, b: Float, nameP: TextPaint, sizeP: TextPaint) {
            val c = canvas
            val w = r - l; val h = b - t; val cx = (l + r) / 2; val cy = (t + b) / 2
            nameP.textAlign = Paint.Align.CENTER; sizeP.textAlign = Paint.Align.CENTER
            val nameW = nameP.measureText(name); val sizeW = sizeP.measureText(size)
            when {
                h >= 20f && w >= maxOf(nameW, sizeW) + 4f -> {
                    c.drawText(name, cx, cy - 1f, nameP); c.drawText(size, cx, cy + 7.5f, sizeP)
                }
                h >= 10f && w >= nameW + sizeW + 10f -> {
                    c.drawText(name, cx - sizeW / 2 - 2f, cy + 3f, nameP); c.drawText(size, cx + nameW / 2 + 2f, cy + 3f, sizeP)
                }
                h >= 10f && w >= nameW + 3f -> c.drawText(name, cx, cy + 3f, nameP)
                // a tall narrow strip: write along it
                w >= 10f && h >= maxOf(nameW, sizeW) + 4f -> {
                    c.save(); c.rotate(-90f, cx, cy)
                    if (w >= 18f) { c.drawText(name, cx, cy - 1f, nameP); c.drawText(size, cx, cy + 7.5f, sizeP) }
                    else c.drawText(name, cx, cy + 3f, nameP)
                    c.restore()
                }
                w >= 10f && h >= nameW + 3f -> { c.save(); c.rotate(-90f, cx, cy); c.drawText(name, cx, cy + 3f, nameP); c.restore() }
            }
        }

        fun bar(index: Int, count: Int, b: TimberBar) {
            val barH = 22f
            val title = block(t.barTitle(index, count, timberWood(b.material), withUnit(b.stockLengthMm), withUnit(b.offcutMm.coerceAtLeast(0.0))), bold, contentW)
            ensure(title.height + barH + 16f)
            title.draw(M, y); y += title.height + 3f
            val c = canvas
            val scale = contentW / b.stockLengthMm.toFloat()
            val x0 = M
            c.drawRect(x0, y, x0 + contentW, y + barH, Paint().apply { color = Color.rgb(238, 238, 238) })
            hatch(x0, y, x0 + contentW, y + barH)
            val fill = Paint().apply { color = woodFill(b.material.substringBeforeLast(' '), 0.0, Stock.TIMBER) }
            val edge = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.8f; color = Color.rgb(90, 70, 40) }
            val label = TextPaint().apply { textSize = 8f; isAntiAlias = true; typeface = Typeface.DEFAULT_BOLD }
            val sizeP = TextPaint().apply { textSize = 7f; isAntiAlias = true; color = Color.rgb(50, 50, 50) }
            // in Hebrew the cuts start from the right, the way the page reads
            var at = 0f
            b.cuts.forEach { cu ->
                val w = cu.lengthMm.toFloat() * scale
                val l = if (rtl) x0 + contentW - at - w else x0 + at
                c.drawRect(l, y, l + w, y + barH, fill)
                c.drawRect(l, y, l + w, y + barH, edge)
                centred("P${cu.partIndex + 1}", u(cu.lengthMm), l, y, l + w, y + barH, label, sizeP)
                at += w + (materials?.kerfMm ?: 3.0).toFloat() * scale
            }
            c.drawRect(x0, y, x0 + contentW, y + barH, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = Color.BLACK })
            y += barH + 10f
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    /** Every word on the page, in one language. Part names, woods and notes stay as the plan gives them. */
    private class Txt(
        val locale: Locale,
        val fileSuffix: String,
        val title: String,
        val overall: String,
        val whd: String,
        val allSizes: (String) -> String,
        val woodToBuy: String,
        val wood: String, val kind: String, val size: String, val qty: String,
        val sheet: String, val timber: String,
        val allowance: (kerf: String, trim: String) -> String,
        val check: String,
        val hardware: String, val item: String, val details: String,
        val cutList: String, val part: String, val length: String, val width: String, val thickness: String,
        val material: String, val notes: String,
        val totalPieces: String,
        val steps: String,
        val sheetDiagrams: String, val sheetNote: String,
        val sheetTitle: (i: Int, n: Int, wood: String, used: Int) -> String,
        val onThisSheet: String,
        val timberDiagrams: String,
        val barTitle: (i: Int, n: Int, wood: String, len: String, offcut: String) -> String,
        val page: String,
        val unit: (LengthUnit) -> String,
    ) {
        companion object {
            fun of(lang: PrintLang) = if (lang == PrintLang.HE) HE else EN

            val EN = Txt(
                locale = Locale.UK,
                fileSuffix = "materials",
                title = "MATERIALS AND CUT LIST",
                overall = "Overall size", whd = "W × H × D",
                allSizes = { "All sizes in $it" },
                woodToBuy = "Wood to buy",
                wood = "Wood", kind = "Kind", size = "Size", qty = "Qty",
                sheet = "Sheet", timber = "Timber",
                allowance = { k, tr -> "Allows $k for each saw cut and $tr trimmed off each sheet edge." },
                check = "Check before you buy",
                hardware = "Hardware", item = "Item", details = "Details",
                cutList = "Cut list", part = "Part", length = "Length", width = "Width", thickness = "Thick.",
                material = "Material", notes = "Notes",
                totalPieces = "Pieces to cut",
                steps = "Build steps",
                sheetDiagrams = "Cutting diagrams: sheets",
                sheetNote = "Drawn to scale. Pieces show their number from the cut list and length × width. Hatched areas are offcuts.",
                sheetTitle = { i, n, w, used -> "Sheet $i of $n · $w · $used% used" },
                onThisSheet = "On this sheet",
                timberDiagrams = "Cutting diagrams: timber lengths",
                barTitle = { i, n, w, len, off -> "Length $i of $n · $w · $len long · offcut $off" },
                page = "Page",
                unit = { it.label },
            )

            val HE = Txt(
                locale = Locale.forLanguageTag("he-IL"),
                fileSuffix = "רשימת חומרים",
                title = "רשימת חומרים וחיתוך",
                overall = "מידות כלליות", whd = "רוחב × גובה × עומק",
                allSizes = { "כל המידות ב$it" },
                woodToBuy = "עץ ולוחות לקנייה",
                wood = "עץ / לוח", kind = "סוג", size = "מידה", qty = "כמות",
                sheet = "לוח", timber = "קורה",
                allowance = { k, tr -> "כולל $k לכל חיתוך מסור ו־$tr יישור בכל שפת לוח." },
                check = "לבדוק לפני הקנייה",
                hardware = "פרזול וחומרי עזר", item = "פריט", details = "פרטים",
                cutList = "רשימת חיתוך", part = "חלק", length = "אורך", width = "רוחב", thickness = "עובי",
                material = "חומר", notes = "הערות",
                totalPieces = "סה״כ חלקים לחיתוך",
                steps = "שלבי הבנייה",
                sheetDiagrams = "תרשימי חיתוך: לוחות",
                sheetNote = "בקנה מידה. על כל חלק מסומן מספרו ברשימת החיתוך ואורך × רוחב. אזורים מקווקווים הם שאריות.",
                sheetTitle = { i, n, w, used -> "לוח $i מתוך $n · $w · ניצול $used%" },
                onThisSheet = "בלוח זה",
                timberDiagrams = "תרשימי חיתוך: קורות",
                barTitle = { i, n, w, len, off -> "קורה $i מתוך $n · $w · אורך $len · שארית $off" },
                page = "עמוד",
                unit = { when (it) { LengthUnit.MM -> "מ״מ"; LengthUnit.CM -> "ס״מ"; else -> "מטר" } },
            )
        }
    }
}
