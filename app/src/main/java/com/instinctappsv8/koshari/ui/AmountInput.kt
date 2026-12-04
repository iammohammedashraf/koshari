package com.instinctappsv8.koshari.ui

/**
 * Typed amounts arrive in whichever digits the keyboard produces. Parsing and manual entry accept
 * both sets and normalise to the canonical numeric form before any validation or calculation, so a
 * number typed on an Arabic keyboard is the same number as one typed on an English one (Director
 * Entry 013). Nothing here is display: what is stored stays canonical.
 */
fun toWesternDigits(text: String): String = buildString(text.length) {
    for (c in text) {
        append(
            when (c) {
                in ARABIC_INDIC_ZERO..ARABIC_INDIC_NINE -> WESTERN_ZERO + (c - ARABIC_INDIC_ZERO)
                in EASTERN_ARABIC_ZERO..EASTERN_ARABIC_NINE -> WESTERN_ZERO + (c - EASTERN_ARABIC_ZERO)
                ARABIC_DECIMAL -> '.'
                ARABIC_THOUSANDS -> ','
                else -> c
            },
        )
    }
}

private const val WESTERN_ZERO = '0'
private const val ARABIC_INDIC_ZERO = '\u0660'
private const val ARABIC_INDIC_NINE = '\u0669'
private const val EASTERN_ARABIC_ZERO = '\u06F0'
private const val EASTERN_ARABIC_NINE = '\u06F9'
private const val ARABIC_DECIMAL = '\u066B'
private const val ARABIC_THOUSANDS = '\u066C'
