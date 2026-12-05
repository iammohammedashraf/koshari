package com.instinctappsv8.koshari.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits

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
    val settings = LocalSettings.current
    // F-124: hiding balances is a display rule, so it applies wherever an amount is drawn rather
    // than only on the one screen that was written after the setting existed.
    if (settings.hideBalance) return stringResource(R.string.amount_hidden)
    val language = LocalConfiguration.current.locales[0].language
    val arabicDigits = usesArabicIndicDigits(settings.digits, language)
    return amountText(money.format(), arabicDigits, stringResource(R.string.amount_with_currency))
}

/**
 * The whole displayed amount: the pattern from the string files, the digits of the locale, and the
 * isolate around the number. Pure, so the digit rules can be tested without a screen.
 */
fun amountText(formatted: String, language: String, pattern: String): String =
    amountText(formatted, arabicDigits = language == "ar", pattern = pattern)

/** The same, with the digit set decided by the setting rather than by the language (F-124). */
fun amountText(formatted: String, arabicDigits: Boolean, pattern: String): String {
    val digits = if (arabicDigits) toArabicIndicDigits(formatted) else formatted
    return pattern.format("\u2066" + digits + "\u2069")
}

/** Western digits as Arabic-Indic ones: 0-9 becomes U+0660 to U+0669. Everything else is untouched. */
fun toArabicIndicDigits(text: String): String = buildString(text.length) {
    for (c in text) append(if (c in '0'..'9') ARABIC_INDIC_ZERO + (c - WESTERN_ZERO) else c)
}

private const val WESTERN_ZERO = '0'
private const val ARABIC_INDIC_ZERO = '\u0660'
private const val ARABIC_INDIC_NINE = '\u0669'
