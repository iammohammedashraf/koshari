package com.instinctappsv8.koshari.money

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/**
 * An amount of money: whole minor units as an integer plus a currency code (P-01).
 *
 * Nothing here is a floating point number. Rates and percentages are exact
 * [BigDecimal]s. Rounding happens once, half up, at the moment a value is
 * posted or converted, never in the middle of a calculation.
 */
data class Money(val minor: Long, val currency: Currency) : Comparable<Money> {

    private fun requireSameCurrency(other: Money) {
        require(currency == other.currency) {
            "Currency mismatch: ${currency.code} vs ${other.currency.code}"
        }
    }

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.addExact(minor, other.minor), currency)
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.subtractExact(minor, other.minor), currency)
    }

    operator fun unaryMinus(): Money = Money(Math.negateExact(minor), currency)

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return minor.compareTo(other.minor)
    }

    fun isZero(): Boolean = minor == 0L

    /**
     * Multiply by an exact decimal rate (interest percentage, ratio). The product
     * is rounded half up to whole minor units, once, on the result (P-01).
     */
    fun times(rate: BigDecimal): Money {
        val scaled = BigDecimal(minor).multiply(rate).setScale(0, RoundingMode.HALF_UP)
        return Money(scaled.longValueExact(), currency)
    }

    /**
     * Multiply with an explicit rounding mode, for projections that must not
     * overstate: an expected-income haircut rounds down (FLOOR), so a piastre
     * at 50% confidence projects as 0, not 1 (P-01's single rounding still
     * happens once, on the result).
     */
    fun times(rate: BigDecimal, rounding: RoundingMode): Money {
        val scaled = BigDecimal(minor).multiply(rate).setScale(0, rounding)
        return Money(scaled.longValueExact(), currency)
    }

    /**
     * Split into [parts] equal parts in whole minor units. Leftover minor units go
     * to the first parts, so the parts always add back to the total exactly (P-01).
     * Example: 1,000.00 into 3 = 333.34 + 333.33 + 333.33.
     */
    fun split(parts: Int): List<Money> {
        require(parts > 0) { "parts must be positive, got $parts" }
        val base = minor / parts
        val leftover = (minor % parts).toInt()
        val step = if (leftover > 0) 1L else -1L
        return (0 until parts).map { i ->
            Money(base + if (i < abs(leftover)) step else 0L, currency)
        }
    }

    /**
     * Display form with the currency's decimals, Western digits and a true minus
     * sign, no currency symbol: 1,234.50 / -1,234.50 / 500 (JPY) / 1.234 (KWD).
     * The bidi-isolate wrapping for RTL text lives in the ui formatting module
     * (docs/08-font-lab.md); this is the raw numeric string only.
     */
    fun format(): String {
        val d = currency.decimals
        val negative = minor < 0
        val raw = minor.toString().removePrefix("-").padStart(d + 1, '0')
        val intPart = if (d == 0) raw else raw.dropLast(d)
        val fracPart = if (d == 0) "" else "." + raw.takeLast(d)
        val grouped = intPart.reversed().chunked(3).joinToString(",").reversed()
        return (if (negative) "\u2212" else "") + grouped + fracPart
    }

    companion object {
        fun zero(currency: Currency): Money = Money(0L, currency)

        /**
         * Create from a major-unit decimal ("12,000.00" as 12000.00 -> 1200000 piastres
         * for EGP). Conversion rounds half up to whole minor units: this is a posting
         * moment, so P-01's single-rounding rule applies here.
         */
        fun ofMajor(amount: BigDecimal, currency: Currency): Money {
            val minor = amount
                .movePointRight(currency.decimals)
                .setScale(0, RoundingMode.HALF_UP)
            return Money(minor.longValueExact(), currency)
        }

        fun ofMajor(amount: String, currency: Currency): Money =
            ofMajor(BigDecimal(amount), currency)

        fun ofMinor(minor: Long, currency: Currency): Money = Money(minor, currency)
    }
}
