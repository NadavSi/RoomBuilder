package com.roombuilder.app.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.math.RoundingMode

enum class LengthUnit(val label: String, val perMm: Double, val decimals: Int) {
    MM("mm", 1.0, 0),
    CM("cm", 0.1, 1),
    M("m", 0.001, 3),
}

/**
 * The unit the user sees and types lengths in. Everything is stored in mm; this only converts at the
 * edges. Compose state, so screens redraw when it changes in Settings.
 */
object Units {
    var unit by mutableStateOf(LengthUnit.MM)

    /** Just the number in [u], trimmed: 1800 mm -> "180" (cm), 1234 mm -> "1.234" (m). */
    fun num(mm: Double, u: LengthUnit = unit): String {
        if (mm.isNaN() || mm.isInfinite()) return "?"
        val v = BigDecimal(mm * u.perMm).setScale(u.decimals, RoundingMode.HALF_UP).stripTrailingZeros()
        return if (v.signum() == 0) "0" else v.toPlainString()
    }

    fun fmt(mm: Double, u: LengthUnit = unit): String = "${num(mm, u)} ${u.label}"

    /** "180 × 30 × 1.8 cm" */
    fun dims(vararg mm: Double, u: LengthUnit = unit): String =
        mm.joinToString(" × ") { num(it, u) } + " ${u.label}"

    /**
     * Reads what the user typed as mm. A bare number is in [u]; "120cm", "1.2 m" or "1200mm" name
     * their own unit. A comma works as the decimal point.
     */
    fun parse(text: String, u: LengthUnit = unit): Double? {
        val t = text.trim().lowercase().replace(',', '.')
        val m = Regex("""^(\d*\.?\d+)\s*(mm|cm|m)?$""").find(t) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        val unitOf = when (m.groupValues[2]) {
            "mm" -> LengthUnit.MM; "cm" -> LengthUnit.CM; "m" -> LengthUnit.M; else -> u
        }
        return v / unitOf.perMm
    }
}
