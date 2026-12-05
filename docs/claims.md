# Documented functionality and where it lives

One row per claim the README makes about working behaviour. The implementation and test columns are
what `ci/docs-check.sh` verifies: if a named path or test disappears, the build fails. A row is added
or moved by a person, never generated, and it cites the ruling that put the feature in scope.

Status values: `implemented`, `partial`, `planned`. Only `implemented` rows belong in the README's
"What works today" section.

| F-id | Claim | Status | Implementation | Test | Ruling |
| --- | --- | --- | --- | --- | --- |
| F-001 | Accounts list shows balances and archived accounts | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/AccountsView.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/AccountsViewBuilderTest.kt` | D-019 |
| F-001 | Add account for six kinds, cycle days for card and pay-later, limit for cards | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/AddAccountFlow.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/AddAccountFlowTest.kt` | F-001, P-13 |
| F-003 | A credit card is its own liability account with cycle days and limit | implemented | `core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Model.kt` | `core-plans/src/test/kotlin/com/instinctappsv8/koshari/plans/CardCycleTest.kt` | D-023 |
| F-070 | Statement draft, issue, and a cycle frozen at issue | implemented | `core-plans/src/main/kotlin/com/instinctappsv8/koshari/plans/CardStatements.kt` | `core-plans/src/test/kotlin/com/instinctappsv8/koshari/plans/CardStatementsTest.kt` | D-017, D-018 |
| F-070 | Settle a card as a transfer, including overpayment as card credit | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/SettleFlow.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/SettleFlowTest.kt` | D-016 |
| F-003 | Minimum payment is stored as typed and never calculated | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/CardStatementScreen.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/CardStatementScreenshotTest.kt` | D-016 |
| D-026 | Arabic money displays Arabic-Indic digits, English unchanged | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/MoneyText.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/MoneyDigitsTest.kt` | D-026 |
| F-102 | Spending by category and a monthly trend over a chosen period, with an edit neutral in every period and a delete cancelling from its own date | partial | `core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Reporting.kt` | `core-ledger/src/test/kotlin/com/instinctappsv8/koshari/ledger/ReportingTest.kt` | F-102 |
| F-104 | Average and median month and a savings rate whose denominator is the income recorded in those months | partial | `core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Reporting.kt` | `core-ledger/src/test/kotlin/com/instinctappsv8/koshari/ledger/ReportingStatsTest.kt` | F-104 |
| F-132 | A backup file from another app is validated before import and blocked when unsafe | partial | `core-importer/src/main/kotlin/com/instinctappsv8/koshari/importer/LegacyBackup.kt` | `core-importer/src/test/kotlin/com/instinctappsv8/koshari/importer/ImporterTest.kt` | D-025 |
| F-103 | A year still in progress reports only the months that have happened, in its total, its average and its bars alike, and a savings rate with no income behind it is absent rather than 0% | partial | `app/src/main/java/com/instinctappsv8/koshari/ui/InsightsView.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/InsightsViewTest.kt` | F-103 |
| F-020 | Record an income or an expense with its amount, date, account, category and an optional note, in one form with a switch between the two | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/EntryScreen.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/EntryScreenTest.kt` | F-020 |
| F-020 | An entry is refused with every reason it cannot be posted, and nothing is written when it is refused | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/EntryFlow.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/EntryFlowTest.kt` | F-020 |
| D-030 | A category can be created from the entry form with a name and the kind of the entry, and it counts as spending only for an expense | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/EntryFlow.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/EntryFlowTest.kt` | D-030 |
| F-130 | A backup is one versioned file, in clear or encrypted with a passphrase, and a complete backup keeps the shape an older app can read | implemented | `data/src/main/kotlin/com/instinctappsv8/koshari/data/Backup.kt` | `data/src/test/kotlin/com/instinctappsv8/koshari/data/BackupTest.kt` | F-130 |
| F-130 | A backup can leave out the optional record groups, and restore refuses a file that carries data from a group it does not list | implemented | `data/src/main/kotlin/com/instinctappsv8/koshari/data/Backup.kt` | `data/src/test/kotlin/com/instinctappsv8/koshari/data/BackupSelectiveTest.kt` | F-130 |
| F-130 | A restore is validated before it replaces anything, the replaced ledger is kept, and the last restore can be undone | implemented | `data/src/main/kotlin/com/instinctappsv8/koshari/data/BackupService.kt` | `data/src/test/kotlin/com/instinctappsv8/koshari/data/BackupServiceTest.kt` | F-130 |
| F-130 | Back up and restore from one screen, in both languages, with the ledger stated as always included | implemented | `app/src/main/java/com/instinctappsv8/koshari/ui/BackupScreen.kt` | `app/src/test/java/com/instinctappsv8/koshari/ui/BackupScreenTest.kt` | F-130 |
