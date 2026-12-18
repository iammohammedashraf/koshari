package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class Gam3yaTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private val claim = Account("claim", "Gam3ya paid in", AccountKind.SAVINGS)
    private val owed = Account("owed", "Gam3ya owed", AccountKind.PAYLATER)
    private val claim2 = Account("claim2", "Gam3ya 2 paid in", AccountKind.SAVINGS)
    private val owed2 = Account("owed2", "Gam3ya 2 owed", AccountKind.PAYLATER)
    private val card = Account("card", "Card", AccountKind.CARD)
    private val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val fee = Category("fee", "Gam3ya fee", CategoryKind.EXPENSE)
    private val t0 = Instant.parse("2027-01-01T10:00:00Z")
    private fun d(m: Int) = LocalDate.parse("2027-01-01").plusMonths(m.toLong() - 1)

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash, claim, owed, card, claim2, owed2).associateBy { it.id }, listOf(open, fee).associateBy { it.id })
        l.postOpeningBalance("cash", egp("50000"), "open", d(1), t0)
        return l
    }

    /**
     * Issue 119, item 10: a caller that lost the object it was handed can get it back. Every posting
     * call refuses a stale copy, so before this the only ways out were to give up or to start the
     * circle again; the ledger hands back the state it issued with the version that goes with it.
     */
    @Test fun a_lost_snapshot_can_be_read_back_and_the_next_call_accepted() {
        val l = ledger()
        val issued = l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        l.payGam3yaContribution(issued, "cash", d(1), t0)

        // The caller's copy is stale now and the next call refuses it, as it must.
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(issued, "cash", d(2), t0) }
        // The re-read carries the state and the version; the copy rebuilt from it is accepted.
        val reread = requireNotNull(l.reissueSnapshot(issued.id))
        val rebuilt = (reread.state as Gam3ya).copy(snapshotVersion = reread.version)
        val after = l.payGam3yaContribution(rebuilt, "cash", d(2), t0)
        // Two contributions of 1,000 each; the circle started with none paid.
        assertEquals(egp("2000"), after.claim)
        assertTrue(l.integrityCheck().isEmpty())
    }

    // P-09 worked example: 10 members, 1,000 a month, turn month 4, no fee.
    // Under B the net worth effect is 0 in every month; asset 4,000 used up and liability 6,000 opens in month 4.
    @Test fun worked_example_net_worth_never_moves() {
        val l = ledger()
        val base = l.netWorth()
        var g = l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        for (m in 1..10) {
            g = l.payGam3yaContribution(g, "cash", d(m), t0)
            if (m == 4) {
                assertEquals(egp("4000"), g.claim)
                g = l.receiveGam3yaPot(g, "cash", d(m), t0)
                assertEquals(egp("0"), g.claim)
                assertEquals(egp("6000"), g.obligation)
                assertEquals(egp("0"), l.balanceOf("claim"))
                assertEquals(egp("-6000"), l.balanceOf("owed"))
            }
            assertEquals(base, l.netWorth(), "net worth moved in month $m")
        }
        assertEquals(egp("0"), g.obligation)
        assertEquals(egp("0"), l.balanceOf("owed"))
        // cash: 50,000 - 10 x 1,000 + 10,000 pot
        assertEquals(egp("50000"), l.balanceOf("cash"))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun claim_is_an_asset_before_the_pot_arrives() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        g = l.payGam3yaContribution(g, "cash", d(1), t0)
        g = l.payGam3yaContribution(g, "cash", d(2), t0)
        assertEquals(egp("2000"), l.balanceOf("claim"))
        assertEquals(egp("48000"), l.balanceOf("cash"))
        assertEquals(egp("50000"), l.netWorth())
    }

    @Test fun admin_fee_is_the_only_net_worth_change() {
        val l = ledger()
        val g = l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        l.postGam3yaFee(g, "cash", "fee", egp("50"), d(1), t0)
        assertEquals(egp("49950"), l.netWorth())
        assertEquals(egp("50"), l.totalSpending())
    }

    @Test fun last_turn_leaves_no_obligation_and_no_zero_leg() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 3, egp("100"), 3)
        repeat(3) { g = l.payGam3yaContribution(g, "cash", d(it + 1), t0) }
        g = l.receiveGam3yaPot(g, "cash", d(3), t0)
        assertEquals(egp("0"), g.obligation)
        assertEquals(egp("50000"), l.balanceOf("cash"))
        assertTrue(l.events.last().legs.size == 2)
    }

    @Test fun receiving_before_your_turn_month_is_rejected() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        repeat(3) { g = l.payGam3yaContribution(g, "cash", d(it + 1), t0) }
        assertFailsWith<IllegalArgumentException> { l.receiveGam3yaPot(g, "cash", d(3), t0) }
        assertEquals(egp("47000"), l.balanceOf("cash"))
    }

    @Test fun pot_cannot_be_received_twice_or_overpaid() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 2, egp("100"), 1)
        g = l.payGam3yaContribution(g, "cash", d(1), t0)
        val received = l.receiveGam3yaPot(g, "cash", d(1), t0)
        assertFailsWith<IllegalArgumentException> { l.receiveGam3yaPot(received, "cash", d(1), t0) }
        val done = l.payGam3yaContribution(received, "cash", d(2), t0)
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(done, "cash", d(3), t0) }
    }

    @Test fun stale_snapshot_cannot_double_post() {
        val l = ledger()
        val g = l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        l.payGam3yaContribution(g, "cash", d(1), t0)
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(g, "cash", d(1), t0) }
        assertEquals(egp("49000"), l.balanceOf("cash"))
    }

    @Test fun wrong_account_kinds_and_bad_terms_are_rejected() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("cash", "owed", 10, egp("1000"), 4) }
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim", "card", 10, egp("1000"), 4) }
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim", "owed", 1, egp("1000"), 1) }
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim", "owed", 10, egp("1000"), 11) }
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim", "owed", 10, egp("0"), 4) }
    }

    @Test fun contribution_and_payout_cannot_be_reversed() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 2, egp("100"), 1)
        g = l.payGam3yaContribution(g, "cash", d(1), t0)
        val payId = l.events.last().id
        assertFailsWith<IllegalArgumentException> { l.reverse(payId, d(1), t0) }
        l.receiveGam3yaPot(g, "cash", d(1), t0)
        assertFailsWith<IllegalArgumentException> { l.reverse(l.events.last().id, d(1), t0) }
    }

    // DeepSeek P-09 round 1: forged / tampered copies must fail closed.
    @Test fun tampered_counters_with_same_version_are_rejected() {
        val l = ledger()
        val g = l.payGam3yaContribution(l.startGam3ya("claim", "owed", 10, egp("1000"), 4), "cash", d(1), t0)
        val bad = g.copy(contributionsPaid = 0)
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(bad, "cash", d(2), t0) }
        assertEquals(egp("49000"), l.balanceOf("cash"))
    }

    @Test fun unknown_id_or_forged_accounts_are_rejected() {
        val l = ledger()
        l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        val forged = Gam3ya("x", "cash", "owed", 2, egp("1000"), 1, contributionsPaid = 1)
        assertFailsWith<IllegalArgumentException> { l.receiveGam3yaPot(forged, "card", d(1), t0) }
        val forgedTerms = Gam3ya("y", "claim", "owed", 2, egp("1000"), 1, contributionsPaid = 1)
        assertFailsWith<IllegalArgumentException> { l.receiveGam3yaPot(forgedTerms, "cash", d(1), t0) }
        assertEquals(egp("50000"), l.netWorth())
    }

    @Test fun changed_terms_on_a_real_gam3ya_are_rejected() {
        val l = ledger()
        val g = l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(g.copy(monthly = egp("1")), "cash", d(1), t0) }
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(g.copy(turnMonth = 1), "cash", d(1), t0) }
    }

    @Test fun receiving_into_a_card_or_funding_from_one_is_rejected() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 2, egp("100"), 1)
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(g, "card", d(1), t0) }
        g = l.payGam3yaContribution(g, "cash", d(1), t0)
        assertFailsWith<IllegalArgumentException> { l.receiveGam3yaPot(g, "card", d(1), t0) }
    }

    @Test fun pot_overflow_and_member_bounds_are_rejected() {
        val l = ledger()
        assertFailsWith<ArithmeticException> {
            l.startGam3ya("claim", "owed", 2, Money.ofMinor(Long.MAX_VALUE / 2 + 1, Currency.EGP), 1)
        }
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim", "owed", 1201, egp("1"), 1) }
    }

    @Test fun accounts_are_exclusive_and_closed_to_other_postings() {
        val l = ledger()
        l.startGam3ya("claim", "owed", 10, egp("1000"), 4)
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim", "owed", 10, egp("1000"), 4) }
        assertFailsWith<IllegalArgumentException> {
            l.postTransfer("cash", "claim", egp("5"), d(1), t0)
        }
    }

    // DeepSeek P-09 round 2.
    @Test fun another_gam3yas_bound_accounts_cannot_fund_or_receive() {
        val l = ledger()
        val g1 = l.payGam3yaContribution(l.startGam3ya("claim", "owed", 10, egp("1000"), 4), "cash", d(1), t0)
        val g2 = l.startGam3ya("claim2", "owed2", 2, egp("100"), 1)
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(g2, "claim", d(1), t0) }
        assertFailsWith<IllegalArgumentException> { l.postGam3yaFee(g2, "claim", "fee", egp("5"), d(1), t0) }
        val paid2 = l.payGam3yaContribution(g2, "cash", d(1), t0)
        assertFailsWith<IllegalArgumentException> { l.receiveGam3yaPot(paid2, "claim", d(1), t0) }
        assertEquals(egp("1000"), l.balanceOf("claim"))
        l.payGam3yaContribution(g1, "cash", d(2), t0)
    }

    @Test fun finished_gam3ya_cannot_be_reset_by_a_copy() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 3, egp("100"), 3)
        repeat(3) { g = l.payGam3yaContribution(g, "cash", d(it + 1), t0) }
        g = l.receiveGam3yaPot(g, "cash", d(3), t0)
        val reset = g.copy(received = false, contributionsPaid = 0)
        assertFailsWith<IllegalArgumentException> { l.payGam3yaContribution(reset, "cash", d(4), t0) }
        assertFailsWith<IllegalArgumentException> { l.receiveGam3yaPot(reset.copy(contributionsPaid = 3), "cash", d(4), t0) }
        assertEquals(egp("50000"), l.balanceOf("cash"))
    }

    // DeepSeek P-09 round 3: a failed start must not leave an orphan binding.
    @Test fun failed_start_does_not_leave_the_claim_account_bound() {
        val l = ledger()
        l.startGam3ya("claim", "owed", 2, egp("100"), 1)
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim2", "owed", 2, egp("100"), 1) }
        assertTrue(!l.isAccountBound("claim2"))
        l.startGam3ya("claim2", "owed2", 2, egp("100"), 1)
    }

    // DeepSeek P-09 round 4: pre-seeded reserved-note events must not count as history.
    @Test fun accounts_with_prior_history_cannot_start_a_gam3ya() {
        val l = ledger()
        l.postTransfer("cash", "claim", egp("10"), d(1), t0, note = "Gam3ya contribution")
        l.postTransfer("claim", "cash", egp("10"), d(1), t0)
        assertEquals(egp("0"), l.balanceOf("claim"))
        assertFailsWith<IllegalArgumentException> { l.startGam3ya("claim", "owed", 2, egp("100"), 1) }
        assertTrue(!l.isAccountBound("claim") && !l.isAccountBound("owed"))
    }

    // DeepSeek P-09 round 5 (refuted against code): Ledger.edit already refuses protected events and
    // replacements that touch a bound account. This test pins that behaviour.
    @Test fun protected_gam3ya_events_cannot_be_edited() {
        val l = ledger()
        var g = l.startGam3ya("claim", "owed", 2, egp("100"), 1)
        g = l.payGam3yaContribution(g, "cash", d(1), t0)
        val contribution = l.events.last()
        val replacement = contribution.copy(id = "r1", legs = contribution.legs.map { it.copy(id = "r1" + it.id, amount = egp("0")) })
        assertFailsWith<IllegalArgumentException> { l.edit(contribution.id, replacement, t0) }
        l.receiveGam3yaPot(g, "cash", d(1), t0)
        val payout = l.events.last()
        assertFailsWith<IllegalArgumentException> { l.edit(payout.id, payout.copy(id = "r2", note = "x"), t0) }
        assertEquals(egp("100"), l.balanceOf("owed").let { -it })
    }
}
