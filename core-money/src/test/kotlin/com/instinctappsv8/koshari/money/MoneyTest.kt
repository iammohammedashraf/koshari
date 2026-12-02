package com.instinctappsv8.koshari.money

import java.math.BigDecimal
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * P-01 acceptance tests: money representation and rounding.
 * See docs/02-policy-register.md and docs/05-test-plan.md on branch phase0/pack.
 */
class MoneyTest {

    @Test
    fun `P-01 ten additions of 0_10 give exactly 1_00`() {
        val tenPiastres = Money.ofMajor("0.10", Currency.EGP)
        assertEquals(10L, tenPiastres.minor)
        var total = Money.zero(Currency.EGP)
        repeat(10) { total += tenPiastres }
        assertEquals(Money.ofMajor("1.00", Currency.EGP), total)
        assertEquals("1.00", total.format())
    }

    @Test
    fun `P-01 split 1000_00 into 3 gives 333_34 333_33 333_33`() {
        val parts = Money.ofMajor("1000.00", Currency.EGP).split(3)
        assertEquals(
            listOf(
                Money.ofMajor("333.34", Currency.EGP),
                Money.ofMajor("333.33", Currency.EGP),
                Money.ofMajor("333.33", Currency.EGP),
            ),
            parts,
        )
    }

    @Test
    fun `P-01 rounding is half up and happens once at posting`() {
        assertEquals(101L, Money.ofMajor("1.005", Currency.EGP).minor)
        assertEquals(100L, Money.ofMajor("1.004", Currency.EGP).minor)
        assertEquals(-101L, Money.ofMajor("-1.005", Currency.EGP).minor)
    }

    @Test
    fun `P-01 rates are exact decimals rounded once on the result`() {
        val price = Money.ofMajor("12000.00", Currency.EGP)
        // 10% flat fee of 12,000.00 is exactly 1,200.00
        assertEquals(Money.ofMajor("1200.00", Currency.EGP), price.times(BigDecimal("0.10")))
        // One twelfth of the 13,200.00 total is exactly 1,100.00 per instalment
        val instalments = Money.ofMajor("13200.00", Currency.EGP).split(12)
        assertEquals(12, instalments.size)
        assertTrue(instalments.all { it == Money.ofMajor("1100.00", Currency.EGP) })
    }

    @Test
    fun `P-01 each currency has its own decimals`() {
        assertEquals(100L, Money.ofMajor("100", Currency.JPY).minor)
        assertEquals("100", Money.ofMajor("100", Currency.JPY).format())
        assertEquals(1234L, Money.ofMajor("1.234", Currency.KWD).minor)
        assertEquals("1.234", Money.ofMajor("1.234", Currency.KWD).format())
        assertEquals(1000L, Currency.KWD.minorPerMajor)
        assertEquals(1L, Currency.JPY.minorPerMajor)
    }

    @Test
    fun `P-01 property split parts always sum back to the total`() {
        val rng = Random(20261202)
        repeat(2_000) {
            val total = Money(rng.nextLong(0, 10_000_000), Currency.EGP)
            val partsCount = rng.nextInt(1, 40)
            val parts = total.split(partsCount)
            assertEquals(partsCount, parts.size)
            assertEquals(total, parts.reduce { a, b -> a + b })
            val minors = parts.map { it.minor }
            assertTrue(minors.max() - minors.min() <= 1, "parts differ by more than one minor unit")
            // P-01 determinism: the leftover minor units go to the FIRST parts,
            // never scattered or back-loaded (S-1).
            val base = total.minor / partsCount
            val leftover = kotlin.math.abs((total.minor % partsCount).toInt())
            minors.forEachIndexed { i, m ->
                val expected = base + if (i < leftover) (if (total.minor % partsCount > 0) 1L else if (total.minor % partsCount < 0) -1L else 0L) else 0L
                assertEquals(expected, m, "part $i of $partsCount for total ${total.minor}")
            }
        }
    }

    @Test
    fun `P-01 property negative split mirrors positive split`() {
        val rng = Random(7)
        repeat(1_000) {
            val magnitude = Money(rng.nextLong(0, 10_000_000), Currency.EGP)
            val partsCount = rng.nextInt(1, 20)
            val negativeParts = (-magnitude).split(partsCount)
            assertEquals(magnitude.split(partsCount).map { -it }, negativeParts)
        }
    }

    @Test
    fun `P-01 arithmetic rejects mixed currencies`() {
        val egp = Money.ofMajor("1.00", Currency.EGP)
        val jpy = Money.ofMajor("1", Currency.JPY)
        assertFailsWith<IllegalArgumentException> { egp + jpy }
        assertFailsWith<IllegalArgumentException> { egp - jpy }
        assertFailsWith<IllegalArgumentException> { egp.compareTo(jpy) }
    }

    @Test
    fun `P-12 Koshari 1_0 rejects non-EGP input`() {
        Koshari10.requireEgp(Money.ofMajor("5.00", Currency.EGP))
        assertFailsWith<IllegalArgumentException> {
            Koshari10.requireEgp(Money.ofMajor("5", Currency.JPY))
        }
        assertFailsWith<IllegalArgumentException> {
            Koshari10.requireEgp(Money.ofMajor("5.000", Currency.KWD))
        }
    }

    @Test
    fun `format groups thousands and uses a true minus sign`() {
        assertEquals("12,000.00", Money.ofMajor("12000.00", Currency.EGP).format())
        assertEquals("\u22121,245.50", Money.ofMajor("-1245.50", Currency.EGP).format())
        assertEquals("0.05", Money.ofMinor(5, Currency.EGP).format())
        assertEquals("1,000,000.00", Money.ofMajor("1000000.00", Currency.EGP).format())
    }

    @Test
    fun `arithmetic rejects overflow instead of wrapping`() {
        val max = Money(Long.MAX_VALUE, Currency.EGP)
        val min = Money(Long.MIN_VALUE, Currency.EGP)
        val one = Money(1, Currency.EGP)
        assertFailsWith<ArithmeticException> { max + one }
        assertFailsWith<ArithmeticException> { min - one }
        assertFailsWith<ArithmeticException> { -min }
    }

    @Test
    fun `split preserves the total for the extreme negative amount`() {
        val parts = Money(Long.MIN_VALUE, Currency.EGP).split(3)
        assertEquals(3, parts.size)
        assertEquals(Long.MIN_VALUE, parts.sumOf { it.minor })
        assertEquals(Long.MIN_VALUE / 3 - 1, parts[0].minor)
        assertEquals(Long.MIN_VALUE / 3 - 1, parts[1].minor)
        assertEquals(Long.MIN_VALUE / 3, parts[2].minor)
    }

    @Test
    fun `split of a negative amount keeps leftovers in the first parts`() {
        val parts = Money.ofMajor("-1000.00", Currency.EGP).split(3)
        assertEquals(listOf(-33334L, -33333L, -33333L), parts.map { it.minor })
        assertEquals(-100000L, parts.sumOf { it.minor })
    }

    @Test
    fun `format handles the extreme negative amount without a double sign`() {
        assertEquals(
            "\u221292,233,720,368,547,758.08",
            Money(Long.MIN_VALUE, Currency.EGP).format()
        )
    }
}
