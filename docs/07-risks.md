# 7. Risks, dependencies and decisions requiring approval

## 7.1 Decisions I need from you
1. P-05 instalment fee timing (default B).
2. P-06 stored loan schedule with fees, interest, principal allocation (default approve).
3. P-09 Gam3ya accounting (default claim and obligation view).
4. P-10 savings goals as earmarks (default approve).
5. P-12 do you use foreign currency at all?
6. P-16 Outlook lowest-balance rule (default approve).
7. F-071 certificates and term deposits in 1.0 (recommended yes).
8. Scheduled backup to a local folder in 1.0 (recommended yes).
9. Font pairing, after the emulator screenshots (provisional: F, Plus Jakarta Sans plus IBM Plex Sans Arabic, since both give true fixed-width Latin digits).
10. Baseline freeze: please run the A55 checks on build 1.10.2.1 (+46).
11. Whether to push this pack into the repo on a branch.

## 7.2 Risks

| Risk | Impact | Mitigation |
|---|---|---|
| Loss of the signing key | Cannot update the installed app | You hold the key, secure backup, plan in 3.6 |
| Floating-point data in old backups | Tiny mismatches on import | Reconciliation report, documented rounding |
| Policy changes alter your known balances | Surprise | Every change shown with examples, report lists each difference |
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
