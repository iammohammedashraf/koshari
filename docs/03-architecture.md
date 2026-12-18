# 3. Architecture and database model

Agreed by you in your Telegram approvals (messages 46466729 and 46575898): Kotlin, Jetpack Compose, Material 3, minSdk 29 (Android 10), package com.instinctappsv8.koshari, Arabic and English, 24-week estimate. EGP only in 1.0: there is no exchange-rate functionality (see P-12). Everything below is a plan. No app code exists.

## 3.1 Stack (all free)
- Kotlin, Jetpack Compose, Material 3, Navigation Compose.
- Room over SQLite for storage. Dependency injection by plain constructors (no Hilt) to keep the build small.
- WorkManager only for reminders and scheduled local backup.
- Android platform APIs for PDF (PdfDocument), notifications, Storage Access Framework (local folder), file pickers. A small in-house XLSX/CSV writer, no Excel library.
- No INTERNET permission, no analytics, no crash reporting service, no cloud SDK. All of this is declared in the manifest and checked by a CI test.
- Build: Gradle, GitHub Actions (free for private repos within quota, to verify at Phase 1), no paid service.
- Versions proposed (latest stable as I checked them from Google Maven, Maven Central and Gradle on 2026-12-01): AGP 9.5.3, Kotlin 2.4.21, Compose BOM 2026.11.01, Gradle 9.9.3, Room 2.8.5. Re-checked and pinned at Phase 1 start.

## 3.2 Layers
1. `core-money`: Money (minor-unit integer + currency), exact Decimal rates, rounding and splitting. Pure Kotlin, no Android, heavily tested.
2. `core-ledger`: events, posting rules for each policy (P-01..P-20), balance rebuild, integrity check. Pure Kotlin. A `Ledger` is single-threaded and owns no lock: validation and publishing are separate calls, so one thread owns an instance for its whole life and nothing else posts through it. The transaction in `data` serializes the database, not the object.
3. `data`: Room entities, DAOs, migrations, backup format, importer. Every multi-record change runs in one transaction.
4. `domain`: use cases (add transaction, pay loan instalment, etc.) calling core-ledger and data.
5. `ui`: Compose screens, one ViewModel per screen, state as immutable data classes. RTL and numerals handled in one typography/format module.
Dependency rule: ui to domain to core and data. core depends on nothing.

## 3.3 Data model (summary)
All money columns are INTEGER minor units plus a currency code. All ids are random 128-bit text. All dates are local ISO dates, timestamps are UTC milliseconds.

| Table | Purpose and key columns |
|---|---|
| account | id, name, kind (cash, bank, wallet, savings, card, paylater, deposit), currency, opening_event_id, limit_minor, statement_day, due_day, parent_id, archived, include_in_totals |
| category | id, parent_id, name, kind, color, icon_key, sort |
| ledger_event | id, effective_date, created_at, kind, group_id, reverses_event_id, note, source (manual, recurring, import, adjustment) |
| ledger_leg | id, event_id, account_id, category_id, amount_minor (signed), currency, rate_to_main (decimal text), main_amount_minor |
| transfer_link / split_group | link rows tying legs to one user action |
| person | id, name, folder |
| receivable | id, person_id, direction, principal_minor, currency, due_date, status |
| loan | id, name, principal, rate_or_fixed, timing_mode, start_date, term, account_id |
| loan_schedule_row | id, loan_id, due_date, principal_due, interest_due, fees_due, status |
| loan_allocation | payment_event_id, row_id, principal, interest, fees |
| instalment_plan, instalment_row | price, fee, count, per-row principal and fee |
| gam3ya, gam3ya_period | amount, members, turn_period, per-period status, linked event |
| goal, goal_earmark | target, date, earmark amount and funding account |
| budget, budget_period | category, amount, period, rollover flag |
| recurring_rule, recurring_occurrence | schedule, edit scope history, posted or skipped status |
| certificate | principal, rate, dates, yield events |
| exchange_rate (future placeholder only; no exchange-rate logic or functionality in 1.0) | currency, rate_decimal_text, effective_date |
| trash_entry | serialised group, deleted_at |
| settings, backup_log, audit_note | |

Rules enforced by the database: foreign keys on, CHECK that legs of an event sum to zero in main currency where the kind requires it, unique constraints for one posting per recurring occurrence, loan period or Gam3ya period (no double posting).

## 3.4 Migration from the old app
Expensy stays a separate, living project and is never changed, frozen or stopped because of Koshari (your decision, Telegram 46575898). Koshari only reads a backup file that you export from Expensy. EGP only in 1.0; every amount still carries a currency code.
Import reads an Expensy JSON backup, shows a preview (counts, balances, mismatches), converts doubles to minor units with a documented rounding, creates opening events and replays history, then shows a reconciliation report: old balance vs new balance per account. Differences caused by the policy changes are listed, never hidden. The import is blocked if the file is corrupt or from a newer schema.

## 3.5 Backup format
A single versioned container (schema version, app version, created time, SHA-256 of contents). Optional encryption with a passphrase you choose (AES-256-GCM, key from the passphrase with a slow key-derivation function that Android's standard libraries provide). Restore validates the hash first, restores into a temporary database, runs the integrity check, and only then swaps. The previous database is kept until you confirm.

## 3.6 Signing
You hold the release key. It is generated only through a secure flow where the key never appears in chat, and a protected backup copy is delivered to you by a method we agree in Phase 1. Until then only debug builds exist. No key work happens in Phase 0.
