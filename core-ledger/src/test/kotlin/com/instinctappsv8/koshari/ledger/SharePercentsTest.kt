package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The rescaling rule behind the shares a person reads (issue 121, item 57; Owner, 18 December 2026:
 * rescale every share so they sum to 100%).
 */
class SharePercentsTest {

    private fun egp(minor: Long) = Money(minor, Currency.EGP)

    @Test
    fun `three equal slices add up to a hundred`() {
        // 33 + 33 + 33 is 99, and the old per-slice rule left it at that.
        val shares = sharePercentsOf(listOf(egp(100), egp(100), egp(100)))
        assertEquals(listOf(34, 33, 33), shares)
        assertEquals(100, shares!!.sum())
    }

    @Test
    fun `a slice that rounds up does not push the set past a hundred`() {
        // Two thirds and one third: 67 and 33 on their own, and the set is still 100.
        val shares = sharePercentsOf(listOf(egp(200), egp(100)))
        assertEquals(listOf(67, 33), shares)
        assertEquals(100, shares!!.sum())
    }

    @Test
    fun `a set of many small slices still sums to a hundred`() {
        val shares = sharePercentsOf(List(7) { egp(1) })!!
        assertEquals(100, shares.sum())
        // 100 over 7 leaves a remainder, and every slice gets 14 with two of them taking the extra.
        assertEquals(listOf(15, 15, 14, 14, 14, 14, 14), shares)
    }

    @Test
    fun `a negative slice keeps its sign and the set still sums to a hundred`() {
        // A reversal inside the period leaves one category negative. Dropping it would overstate
        // every other share, so it takes part: 300, -100 and 200 out of 400 are 75, -25 and 50.
        val shares = sharePercentsOf(listOf(egp(300), egp(-100), egp(200)))
        assertEquals(listOf(75, -25, 50), shares)
        assertEquals(100, shares!!.sum())
    }

    @Test
    fun `a set with no positive total has no shares`() {
        assertNull(sharePercentsOf(listOf(egp(0), egp(0))))
        assertNull(sharePercentsOf(listOf(egp(-100), egp(50))))
        assertNull(sharePercentsOf(emptyList()))
    }

    @Test
    fun `one slice takes the whole hundred`() {
        assertEquals(listOf(100), sharePercentsOf(listOf(egp(12_345))))
    }
}
