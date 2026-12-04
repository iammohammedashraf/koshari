package com.instinctappsv8.koshari.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.money.Money

/**
 * Money as the locale writes it.
 *
 * English puts the currency before the number with Western digits ("EGP 1,250.50"). Arabic puts
 * its own currency word after the number and writes it in Arabic-Indic digits ("١٬٢٥٠٫٥٠ جنيه" is
 * not what we emit - see below). The number carries a left-to-right isolate so its digits keep
 * their order inside an Arabic layout whatever the surrounding text does.
 *
 * The digits are presentation only. What is stored, computed and exported stays canonical Western
 * digits in [Money]; nothing here touches a value, only how it is drawn.
 */
@Composable
fun moneyText(money: Money): String {
    val language = LocalConfiguration.current.locales[0].language
    return amountText(money.format(), language, stringResource(R.string.amount_with_currency))
}

/**
 * The whole displayed amount: the pattern from the string files, the digits of the locale, and the
 * isolate around the number. Pure, so the digit rules can be tested without a screen.
 */
fun amountText(formatted: String, language: String, pattern: String): String {
    val digits = if (language == "ar") toArabicIndicDigits(formatted) else formatted
    return pattern.format("\u2066" + digits + "\u2069")
}

/** Western digits as Arabic-Indic ones: 0-9 becomes U+0660 to U+0669. Everything else is untouched. */
fun toArabicIndicDigits(text: String): String = buildString(text.length) {
    for (c in text) append(if (c in '0'..'9') ARABIC_INDIC_ZERO + (c - WESTERN_ZERO) else c)
}

/**
 * Western digits from either Arabic set, and the Arabic separators to their Western counterparts,
 * so a number typed on an Arabic keyboard parses the same as one typed on an English keyboard.
 * Accepted: U+0660-U+0669 and U+06F0-U+06F9 digits, U+066B decimal, U+066C thousands.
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
