package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The digit rules for displayed money (D-026, Director Entry 013): Arabic-locale amounts use
 * Arabic-Indic digits including the fraction, English is unchanged, grouping and separators keep
 * their places, and a number typed in either digit set parses the same.
 */
class MoneyDigitsTest {

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)
    private val arabicPattern = "%1\$s \u062C\u0646\u064A\u0647"
    private val englishPattern = "EGP %1\$s"

    @Test
    fun western_digits_map_to_arabic_indic_ones() {
        assertEquals("\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669\u0660", toArabicIndicDigits("1234567890"))
    }

    @Test
    fun mapping_leaves_separators_and_signs_alone() {
        assertEquals("\u0661,\u0662\u0665\u0660.\u0665\u0660", toArabicIndicDigits("1,250.50"))
        assertEquals("\u2212\u0661\u0662\u0663", toArabicIndicDigits("\u2212123"))
    }

    @Test
    fun both_arabic_digit_sets_normalise_to_western() {
        assertEquals("1250.50", toWesternDigits("\u0661\u0662\u0665\u0660\u066B\u0665\u0660"))
        assertEquals("1250.50", toWesternDigits("\u06F1\u06F2\u06F5\u06F0.\u06F5\u06F0"))
        assertEquals("1,250", toWesternDigits("\u0661\u066C\u0662\u0665\u0660"))
        assertEquals("1250.50", toWesternDigits("1250.50"))
    }

    @Test
    fun english_display_is_unchanged_by_the_digit_rule() {
        assertEquals("EGP \u20661,250.50\u2069", amountText(egp("1250.50").format(), "en", englishPattern))
        assertTrue(amountText(egp("10000").format(), "en", englishPattern).contains("10,000.00"))
    }

    @Test
    fun arabic_display_uses_arabic_indic_digits_and_keeps_grouping() {
        val shown = amountText(egp("1250.50").format(), "ar", arabicPattern)
        assertTrue("expected Arabic-Indic digits in: $shown", shown.any { it in '\u0660'..'\u0669' })
        assertFalse("no Western digit may survive in an Arabic amount: $shown", shown.any { it in '0'..'9' })
        assertTrue("the fraction must convert too: $shown", shown.contains("\u066B") || shown.contains("."))
        assertTrue("the fraction digits must convert: $shown", shown.contains("\u0665\u0660"))
        assertTrue("grouping must survive: $shown", shown.contains(","))
        assertTrue("the currency word must be there: $shown", shown.contains("\u062C\u0646\u064A\u0647"))
    }

    @Test
    fun grouping_and_decimals_hold_across_magnitudes() {
        assertEquals(
            "\u2066\u0661\u0660,\u0660\u0660\u0660.\u0660\u0660\u2069",
            amountText(egp("10000").format(), "ar", "%1\$s"),
        )
        assertEquals(
            "\u2066\u0663,\u0663\u0661\u0662.\u0667\u0665\u2069",
            amountText(egp("3312.75").format(), "ar", "%1\$s"),
        )
        assertEquals(
            "\u2066\u0665\u0660\u0660.\u0660\u0660\u2069",
            amountText(egp("500").format(), "ar", "%1\$s"),
        )
    }

    @Test
    fun a_negative_amount_keeps_its_minus_sign_outside_the_digit_run() {
        val shown = amountText(egp("-1250.50").format(), "ar", "%1\$s")
        assertTrue("expected the true minus sign: $shown", shown.contains("\u2212"))
        assertTrue(shown.contains("\u0661,\u0662\u0665\u0660"))
    }

    @Test
    fun parsing_accepts_both_digit_sets() {
        assertEquals(AddAccountFlow.parseAmount("1,250.50"), AddAccountFlow.parseAmount("\u0661\u066C\u0662\u0665\u0660\u066B\u0665\u0660"))
        assertEquals(AddAccountFlow.parseAmount("1250.50"), AddAccountFlow.parseAmount("\u06F1\u06F2\u06F5\u06F0.\u06F5\u06F0"))
        assertEquals(egp("1250.50"), AddAccountFlow.parseAmount("\u0661\u0662\u0665\u0660.\u0665\u0660"))
    }
}
