# 7. Risks, dependencies and decisions requiring approval

## 7.0 Decided
- 2026-12-01 (Telegram 46575898): all recommended defaults approved. EGP only in 1.0, no exchange-rate functionality. Expensy and Koshari fully separate, Expensy never frozen. Certificates in 1.0. P-05 option B, Gam3ya claim/obligation, chronological safe-to-spend. Real Android font test before the font choice.
- 2026-12-02 (Telegram 46678760): font pairing confirmed, option F: Plus Jakarta Sans + IBM Plex Sans Arabic, Western digits as the default. Final rendering check on your A55 later, before release. Pack corrections to 3.1 and 7.1 requested. Phase 1 still needs your explicit approval after you review the finished Phase 0.

## 7.1 Decisions still open
Only one: your explicit approval to start Phase 1, after your final review of this pack. The list below is the original list, kept for the record; every item on it is decided.

1. P-05 instalment fee timing: DECIDED, option B.
2. P-06 stored loan schedule with fees, interest, principal allocation: DECIDED, approved as recommended.
3. P-09 Gam3ya accounting: DECIDED, claim and obligation view.
4. P-10 savings goals as earmarks: DECIDED, approved.
5. P-12 foreign currency: DECIDED, EGP only in 1.0, no exchange-rate functionality; the data model keeps a currency code on every amount for later.
6. P-16 Outlook rule: DECIDED, chronological safe-to-spend.
7. F-071 certificates and term deposits: DECIDED, in 1.0.
8. Scheduled backup to a local folder: DECIDED, in 1.0.
9. Font pairing: DECIDED on 2026-12-02 (Telegram 46678760), option F: Plus Jakarta Sans + IBM Plex Sans Arabic, Western digits by default. The A55 glance before release is a check, not an open decision.
10. Baseline freeze: DECIDED on 2026-12-01 (Telegram 46575898): there is no freeze. Expensy is never frozen, and the old-app record in 6.4 is simply the baseline the inventory was read from.
11. Pushing this pack into the repo: DECIDED and done (branch phase0/pack).

## 7.2 Risks

| Risk | Impact | Mitigation |
|---|---|---|
| Loss of the signing key | Cannot update the installed app | You hold the key, secure backup, plan in 3.6 |
| Floating-point data in old backups | Tiny mismatches on import | Reconciliation report, documented rounding |
| Policy changes alter your known balances | Surprise | Every change shown with examples, report lists each difference |
| Currency expansion later | Rework | Currency code stored on every amount |
| Arabic numerals are not fixed-width in any tested font | Columns can look uneven | Use Latin digits in amounts by default, numeral choice documented |
| Bidirectional text bug (minus sign and dates reorder) | Wrong-looking amounts | Isolate values, use a true minus sign, tested in the prototype |
| Emulator is not an A55 | Font rendering and speed differ | A55 manual checks |
| 24 weeks is an estimate | Delay | Phases with approval gates |
| GPL-3.0 | Limits sharing | Section 6.1 |
| Build tools update often | Breakage | Pin versions |
| Free CI quota | Builds stop | Local builds as fallback |

## 7.3 Dependencies
GitHub private repo and Actions (free tier), your A55 for device checks, your approval at each gate. No spending is required. Nothing paid is proposed.

## 7.4 Not done and why
No Koshari app code, no signing key, no README or licence on the repo main branch, no lawyer review, no cloud services.
