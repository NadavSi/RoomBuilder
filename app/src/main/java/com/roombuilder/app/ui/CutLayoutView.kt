package com.roombuilder.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roombuilder.app.engine.SheetLayout
import com.roombuilder.app.engine.TimberBar
import com.roombuilder.app.model.mm
import com.roombuilder.app.model.Units

private val Wood = Color(0xFFF2DEBA)
private val WoodEdge = Color(0xFF8A6A3B)
private val Waste = Color(0xFFE6E2DC)

@Composable
fun SheetDiagram(index: Int, sheet: SheetLayout) {
    val measurer = rememberTextMeasurer()
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            "Sheet $index · ${sheet.thicknessMm.mm()} mm ${sheet.material} · ${(sheet.efficiency * 100).toInt()}% used · sizes in ${Units.unit.label}",
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        val ratio = (sheet.sheetLengthMm / sheet.sheetWidthMm).toFloat()
        Canvas(Modifier.fillMaxWidth().aspectRatio(ratio)) {
            val scale = size.width / sheet.sheetLengthMm.toFloat()
            drawRect(Waste, size = size)
            drawRect(WoodEdge, size = size, style = Stroke(2f))
            sheet.placements.forEach { pl ->
                val tl = Offset(pl.x.toFloat() * scale, pl.y.toFloat() * scale)
                val sz = Size(pl.length.toFloat() * scale, pl.width.toFloat() * scale)
                drawRect(Wood, tl, sz)
                drawRect(WoodEdge, tl, sz, style = Stroke(1.5f))
                val full = "P${pl.partIndex + 1}  ${Units.num(pl.length)}×${Units.num(pl.width)}"
                val style = TextStyle(fontSize = 9.sp, color = Color.Black)
                val m = measurer.measure(full, style)
                val text = when {
                    m.size.width < sz.width - 6 && m.size.height < sz.height - 2 -> full
                    sz.width > 22 && sz.height > 14 -> "P${pl.partIndex + 1}"
                    else -> null
                }
                if (text != null) drawText(measurer, text, tl + Offset(4f, 2f), style)
            }
        }
    }
}

@Composable
fun TimberDiagram(index: Int, bar: TimberBar) {
    val measurer = rememberTextMeasurer()
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text("Length $index · ${bar.material} · ${Units.fmt(bar.stockLengthMm)} · offcut ${Units.fmt(bar.offcutMm.coerceAtLeast(0.0))}",
            style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val scale = size.width / bar.stockLengthMm.toFloat()
            drawRect(Waste, size = size)
            var x = 0f
            bar.cuts.forEach { c ->
                val w = c.lengthMm.toFloat() * scale
                drawRect(Wood, Offset(x, 0f), Size(w, size.height))
                drawRect(WoodEdge, Offset(x, 0f), Size(w, size.height), style = Stroke(1.5f))
                val t = "P${c.partIndex + 1} ${Units.num(c.lengthMm)}"
                val style = TextStyle(fontSize = 9.sp)
                if (measurer.measure(t, style).size.width < w - 4) drawText(measurer, t, Offset(x + 3f, 6f), style)
                x += w
            }
        }
    }
}
