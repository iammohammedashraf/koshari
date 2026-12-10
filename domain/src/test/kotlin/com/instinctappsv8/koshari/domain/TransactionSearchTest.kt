package com.instinctappsv8.koshari.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-030: what a query means.
 *
 * The two screens that search decide which text a row offers; this decides what the words a person
 * typed match against that text. Both cases below are pinned: what already works today, and what
 * this slice adds.
 */
class TransactionSearchTest {

    private val coffee = listOf("Eating out", "Coffee with Omar")
    private val salary = listOf("Salary", "August pay")

    @Test
    fun `an empty query matches everything, and says it is made of no words`() {
        assertTrue(TransactionSearch.matches("", coffee))
        assertTrue(TransactionSearch.matches("   ", coffee))
        assertEquals(emptyList<String>(), TransactionSearch.terms("   "))
    }

    @Test
    fun `one term is found whatever its case, and surrounding space is ignored`() {
        assertTrue(TransactionSearch.matches("coffee", coffee))
        assertTrue(TransactionSearch.matches("  COFFEE  ", coffee))
        assertTrue(TransactionSearch.matches("Omar", coffee))
        assertFalse(TransactionSearch.matches("petrol", coffee))
    }

    @Test
    fun `a term matches the category as readily as the note`() {
        assertTrue(TransactionSearch.matches("eating", coffee))
        assertTrue(TransactionSearch.matches("salary", salary))
        assertFalse(TransactionSearch.matches("eating", salary))
    }

    @Test
    fun `two words both have to be found, in any order and in either text`() {
        assertTrue(TransactionSearch.matches("coffee omar", coffee))
        assertTrue(TransactionSearch.matches("omar coffee", coffee))
        assertTrue(TransactionSearch.matches("eating omar", coffee))
        assertFalse(TransactionSearch.matches("coffee petrol", coffee))
        assertFalse(TransactionSearch.matches("eating salary", coffee))
    }

    @Test
    fun `a phrase still matches, because a phrase is its words`() {
        assertTrue(TransactionSearch.matches("Coffee with Omar", coffee))
        assertTrue(TransactionSearch.matches("  coffee   with omar ", coffee))
    }

    @Test
    fun `Arabic text is matched as it is typed, and is not transliterated`() {
        val arabic = listOf("طعام", "قهوة مع عمر")
        assertTrue(TransactionSearch.matches("قهوة", arabic))
        assertTrue(TransactionSearch.matches("قهوة عمر", arabic))
        assertFalse("a Latin spelling is not what was written", TransactionSearch.matches("qahwa", arabic))
        assertFalse(
            "an alef with a hamza is a different string, and this rule does not normalise it",
            TransactionSearch.matches("أكل", listOf("اكل")),
        )
    }
}
