package com.paylens.app

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Immutable calculator state. Only complete expressions in the QR amount range can be submitted. */
internal data class PayCalculator(
    val terms: List<String> = emptyList(),
    val entry: String = "",
    val finished: Boolean = false
) {
    private val operators = setOf("+", "−", "×", "÷")
    val expression: String get() = (terms + entry.takeIf { it.isNotEmpty() }).filterNotNull().joinToString(" ")
    private val value: BigDecimal? get() = if (entry.isEmpty() && terms.isNotEmpty()) null else runCatching {
        val tokens = terms + entry.ifEmpty { "0" }
        var total = BigDecimal.ZERO
        var factor = tokens.first().toBigDecimal()
        var sign = 1
        for (i in 1 until tokens.size step 2) {
            val n = tokens[i+1].toBigDecimal()
            when (tokens[i]) {
                "×" -> factor = factor.multiply(n, MathContext.DECIMAL128)
                "÷" -> factor = factor.divide(n, MathContext.DECIMAL128)
                "+" , "−" -> {
                    total = total.add(if (sign == 1) factor else factor.negate())
                    sign = if (tokens[i] == "+") 1 else -1
                    factor = n
                }
            }
        }
        total.add(if (sign == 1) factor else factor.negate()).setScale(2, RoundingMode.HALF_UP)
    }.getOrNull()

    val incomplete: Boolean get() = entry.isEmpty() && terms.isNotEmpty()
    val error: Boolean get() = !incomplete && value == null
    val amount: Long? get() = value?.let {
        if (it < BigDecimal("0.01") || it > BigDecimal("999999.99")) null
        else it.movePointRight(2).longValueExact()
    }
    val display: String get() = when {
        incomplete -> "…"
        error -> "คำนวณไม่ได้"
        else -> value!!.stripTrailingZeros().toPlainString()
    }
    val outOfRange: Boolean get() = value?.let { it.signum() < 0 || it > BigDecimal("999999.99") } == true

    fun key(k: String): PayCalculator {
        if (k == "clear") return PayCalculator()
        if (k == "back") {
            if (entry.isNotEmpty()) return copy(entry = entry.dropLast(1).let { if (it == "-") "" else it }, finished = false)
            if (terms.isNotEmpty()) return copy(terms = terms.dropLast(2), entry = terms[terms.size-2], finished = false)
            return this
        }
        if (k == "=") {
            val n = value ?: return this
            if (n.abs() > BigDecimal("999999.99")) return this
            return PayCalculator(entry = n.stripTrailingZeros().toPlainString(), finished = true)
        }
        if (k in operators) {
            if (incomplete) return copy(terms = terms.dropLast(1) + k)
            if (entry.isEmpty() || terms.size >= 40) return this
            return copy(terms = terms + listOf(entry, k), entry = "", finished = false)
        }
        if (k != "." && (k.length != 1 || k[0] !in '0'..'9')) return this
        val base = if (finished) PayCalculator() else this
        if (k == ".") return if ("." in base.entry) base else base.copy(entry = base.entry.ifEmpty { "0" } + ".")
        if ("." in base.entry && base.entry.substringAfter(".").length >= 2) return base
        val next = (if (base.entry == "0") "" else base.entry) + k
        if (next.length > 10 || next.toBigDecimalOrNull()?.abs()?.let { it > BigDecimal("999999.99") } != false) return base
        return base.copy(entry = next)
    }
}
