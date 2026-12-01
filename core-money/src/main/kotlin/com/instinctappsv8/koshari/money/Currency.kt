package com.instinctappsv8.koshari.money

/**
 * A currency identified by its ISO 4217 code with its own number of minor-unit
 * decimals (P-01: EGP 2, JPY 0, KWD 3).
 *
 * Koshari 1.0 is EGP only (P-12). The currency code exists on every amount from
 * day one so a later version can add currencies without a data rewrite; the
 * 1.0 boundary rejects anything that is not EGP (see [Koshari10.requireEgp]).
 */
enum class Currency(val code: String, val decimals: Int) {
    EGP("EGP", 2),
    JPY("JPY", 0),
    KWD("KWD", 3);

    /** How many minor units make one major unit (100 for EGP, 1 for JPY, 1000 for KWD). */
    val minorPerMajor: Long
        get() {
            var v = 1L
            repeat(decimals) { v *= 10L }
            return v
        }

    companion object {
        fun fromCode(code: String): Currency =
            entries.firstOrNull { it.code == code }
                ?: throw IllegalArgumentException("Unknown currency code: $code")
    }
}
