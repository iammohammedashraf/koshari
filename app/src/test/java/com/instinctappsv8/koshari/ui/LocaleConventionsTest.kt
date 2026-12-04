package com.instinctappsv8.koshari.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two string files must stay a pair, and the Arabic one must not fall back to Latin money.
 *
 * An Arabic screen that shows "EGP" is the bug this guards: the currency belongs in the string
 * files, so the Arabic file carries its own word and never the English one. Arabic-Indic digits
 * are refused for the same reason the app formats every amount itself - a mix of the two digit
 * sets in one list reads as a defect.
 */
class LocaleConventionsTest {

    private fun strings(locale: String): Map<String, String> {
        val f = File("src/main/res/$locale/strings.xml")
        val text = if (f.exists()) f.readText() else File("app/src/main/res/$locale/strings.xml").readText()
        return Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun both_locales_carry_the_same_keys() {
        assertEquals(strings("values").keys, strings("values-ar").keys)
    }

    @Test
    fun arabic_carries_no_latin_currency() {
        val arabic = strings("values-ar")
        val offenders = arabic.filter { (_, v) -> v.contains("EGP") }
        assertTrue("Arabic strings still carry the Latin currency: ${offenders.keys}", offenders.isEmpty())
    }

    /**
     * The digit convention changed with D-026: Arabic amounts are drawn in Arabic-Indic digits, so
     * the Arabic file may carry them. The English file must not - an Arabic-Indic digit in an
     * English screen is the same class of defect as a Latin "EGP" in an Arabic one.
     */
    @Test
    fun english_carries_no_arabic_indic_digits() {
        val english = strings("values")
        val offenders = english.filter { (_, v) ->
            v.any { it in '\u0660'..'\u0669' || it in '\u06F0'..'\u06F9' }
        }
        assertTrue("English strings carry Arabic-Indic digits: ${offenders.keys}", offenders.isEmpty())
    }

    @Test
    fun the_amount_pattern_differs_between_the_locales() {
        val english = strings("values")["amount_with_currency"] ?: ""
        val arabic = strings("values-ar")["amount_with_currency"] ?: ""
        assertTrue("English keeps the currency first", english.startsWith("EGP "))
        assertTrue("Arabic puts its own word after the number", arabic.contains("%1\$s") && !arabic.contains("EGP"))
        assertTrue("the pattern needs its placeholder", english.contains("%1\$s"))
        assertFalse("Arabic must not be the English pattern", arabic == english)
    }
}
