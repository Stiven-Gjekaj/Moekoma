package io.github.stivengjekaj.moekoma.core

import java.math.BigDecimal

/** The text of a number in a field that the user edits. */
object NumberText {
    /** The number with no exponent, and with no ".0" at the end. */
    fun format(number: Double): String =
        if (number.isFinite()) BigDecimal.valueOf(number).let { if (it.signum() == 0) BigDecimal.ZERO else it.stripTrailingZeros() }.toPlainString() else number.toString()

    /** The number of a text, or null. Many keyboards write a comma as the decimal sign. */
    fun parse(text: String, decimal: Boolean): Double? {
        val plain = text.trim().replace(',', '.')
        if (plain.any { !it.isDigit() && it != '.' && it != '-' }) return null
        return plain.toDoubleOrNull()?.takeIf { it.isFinite() && (decimal || it == Math.rint(it)) }
    }
}
