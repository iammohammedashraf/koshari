# Builder's gap report: Gam3ya admin fee

Source: Koshari builder report to Instinct, 2026-12-04 13:37 EET (relayed to the Owner in telegram 58075958). Copied from the builder's message; wording trimmed only for formatting.

What is undecided: P-09 decided the admin fee is an expense, but never decided WHEN and HOW it is charged. F-080 lists "admin fee" as a circle attribute with no schedule. Real Gam3yas run it differently: some admins take a cut from every contribution round, others take it out of the pot at payout. The ledger must post exact expense events on exact dates with exact amounts, so this choice determines the posting dates, the payout math (full pot vs pot minus fee), and when net worth moves. Ruling 55924059: no financial-correctness code until the Owner decides.

Options:
1. Fee per contribution (fixed or %), expensed as each contribution is paid. Matches schemes where the admin skims each round. Tradeoff: more expense events; payout stays the full pot.
2. Fee once from the pot at payout (fixed or %). Simplest: one expense event at payout, pot received is net. Tradeoff: does not fit schemes that charge per round.
3. Support both modes on the circle (per-contribution or at-payout, fixed or %). Most faithful to real Gam3ya variety. Tradeoff: largest code and test surface of the three.

Recommendation: 3 if the owner uses or expects both styles, otherwise 2 as the simplest correct start. Blocked work is 2.4 only; trash/restore and 2.3 proceed meanwhile.
