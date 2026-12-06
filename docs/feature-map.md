# Koshari Phase 1 feature map

As of `main` at `909a44e` (6 December 2026), plus the rows this change completes: F-009 and F-022
move to Done, and F-001 gains its edit half. Every row below describes what exists in that tree. Nothing is inferred from a roadmap, a commit message or an intention.

Scope authority: the approved Phase 0 pack v6, `docs/01-feature-inventory.md` on branch `phase0/pack`. The pack lists 85 features: 41 IN, 24 IN*, 2 IN (new), 7 LATER and 11 OUT. This map covers the 67 in-scope rows, which are the 41 IN, the 24 IN* and the 2 IN (new). The 7 LATER and 11 OUT rows are out of scope and are not listed.

## What the status words mean

- **Done** means the complete feature satisfies its agreed acceptance criteria, with implementation and verification evidence.

- **Partial** means some implementation exists, but one or more acceptance criteria remain unmet or unverified.

- **Not started** means no qualifying implementation evidence exists.

Zero Done does not mean zero working code, and it does not mean the app cannot be used. It means no feature has yet met the complete acceptance-criteria standard this map applies. An engine, a persistence layer or a single screen is not a feature until the whole agreed behaviour is there and verified.

Current counts across the 67 in-scope rows: **6 Done, 36 Partial, 25 Not started.**

## Keeping this file current

A pull request that materially changes a feature's implementation or verification status updates the affected rows in that same pull request. A feature that gains its last missing criterion moves to Done in the change that makes it true; a feature that loses evidence moves back. The as-of commit at the top of this file is updated whenever the map is updated, so a reader can always tell which tree the claims describe.

## The map

| ID | Feature | Class | Status | Implementation and persistence evidence | Tests | Remaining gap | Dependencies |
| --- | --- | --- | --- | --- | --- | --- | --- |
| F-001 | Cash, bank, wallet and savings accounts; opening balance; colour; order; archive | IN | Partial | AccountKind CASH/BANK/WALLET/SAVINGS/DEPOSIT, Model.kt:12; Account fields and archived flag, Model.kt:14; AddAccount UseCases.kt:118; RenameAccount UseCases.kt:433; ArchiveAccount UseCases.kt:444; AccountsScreen.kt; AddAccountFlow.kt; the edit half, ui/EditAccountFlow.kt and ui/EditAccountScreen.kt (rename, archive, restore) | AddAccountFlowTest.kt, SeedDefaultAccountTest.kt, EditAccountFlowTest.kt | No colour, no user-defined order. | none stated |
| F-002 | Debit card linked to a bank account, shares its balance | IN* | Partial | CARD kind Model.kt:12; Cards.kt; CardStatements.kt; CardStatementScreen.kt | CardCyclePersistenceTest.kt | No debit-card-as-view-of-the-linked-account model; no link between a card and a bank account in Account. | none stated |
| F-003 | Credit cards: limit, statement day, due day, minimum payment, reminders | IN* | Partial | creditLimit/statementDay/dueDay on Account Model.kt:14; SetCardCycle UseCases.kt:551; SetStatementMinimum UseCases.kt:598; GetCardStatement UseCases.kt:617; IssueStatement UseCases.kt:635; CardStatements.kt; CardStatementScreen.kt | - | No card reminder is scheduled yet: the notification channel and the daily reminder exist (F-128), the statement-cycle reminder does not. Minimum-payment UI not present. | none stated |
| F-004 | Pay-later accounts (Valu, Fawry+) with parent link and grouping | IN | Partial | PAYLATER kind Model.kt:12; AddCardPurchase UseCases.kt:386; Debts.kt | DebtPersistenceTest.kt | Parent link and grouping not confirmed in the Account model; treat as unverified rather than present. | none stated |
| F-005 | Mobile wallet phone number field | IN | Not started | Account has no phone field, Model.kt:14-24 | - | Needs a field, a migration and the add-account input. | none stated |
| F-006 | Exclude account from totals / from bank total | IN | Not started | No exclusion flag in Account, Model.kt:14; no reference in Ledger totals, Ledger.kt:505 | - | Needs a flag, migration and every total to honour it. | none stated |
| F-007 | Savings account target, yield, lock-until | IN | Not started | SAVINGS and DEPOSIT kinds exist, Model.kt:12; no target/yield/lock fields | - | Informational fields only; needs model, migration and form. | none stated |
| F-009 | Reconcile account or card balance against a real figure | IN* | Done | ReconcileAccount UseCases.kt:351; the form and its rules, ui/ReconcileFlow.kt; the screen, ui/ReconcileScreen.kt | UseCasesTest.kt, ReconcileFlowTest.kt | none. The entry point is in scope through P-19, which is in the approved acceptance register, so this closes a Slice 1 item rather than adding one to D-025's list. | none stated |
| F-011 | Account detail: period strip, filters, search, linked items | IN | Not started | No account detail screen in app/src/main/java/.../ui (15 files, none for account detail) | - | Depends on the transaction query and filter layer, which does not exist. | none stated |
| F-012 | Net worth with history chart and snapshots | IN* | Partial | NetWorthHistory UseCases.kt:415; Ledger.netWorth Ledger.kt:505; snapshot issuing Ledger.kt:176 | NetWorth tests in LedgerTest.kt | No chart, no snapshot screen. | none stated |
| F-020 | Income and expense entry with date, note, category, account | IN | Done | AddExpense UseCases.kt:48; AddIncome UseCases.kt:66; Posting.kt; the form and its rules, ui/EntryFlow.kt; the screen, ui/EntryScreen.kt; inline category creation from the form (D-030); last used account remembered, settings/AppSettings.kt, settings/SettingsStore.kt | EntryFlowTest.kt, EntryScreenTest.kt, UseCasesTest.kt; both locales rendered in EntryScreenTest.kt | none. Amount entry is the plain amount field; F-021's keypad replaces it later without changing these rules. | none stated |
| F-021 | Numeric keypad with an expression evaluator (12+30*2) | IN | Not started | No evaluator in main; AmountInput.kt handles plain amount entry only | - | Needs the evaluator in core-money with tests, then the keypad UI. | none stated |
| F-022 | Transfers between accounts, one record, optional fee with fee account | IN* | Done | AddTransfer UseCases.kt:88; Ledger.post/reverse Ledger.kt:187/231; the form and its rules, ui/TransferFlow.kt; the screen, ui/TransferScreen.kt | UseCasesTest.kt, TransferFlowTest.kt | none. | none stated |
| F-024 | Split transaction across categories | IN | Partial | AddSplitExpense UseCases.kt:369; Splits.kt | SplitsTest.kt; SplitPersistenceTest.kt | No split editor. | none stated |
| F-025 | Split a payment across several accounts | IN | Partial | Splits.kt | SplitPersistenceTest.kt | Cross-account split not confirmed end to end; unverified rather than claimed. | none stated |
| F-026 | Edit, delete with undo, trash with restore, auto-delete after N days | IN* | Partial | EditTransaction UseCases.kt:225; ReverseTransaction :326; DeleteTransaction :465; RestoreTrashEntry :505; PurgeTrashEntry :533; ListTrash :541 | LedgerRestoreTest.kt; TrashPersistenceTest.kt | No trash screen, no undo surface, no scheduled purge job. | none stated |
| F-027 | Bulk edit and bulk date change | IN | Partial | BulkEditTransactions UseCases.kt:294 | EditDateSemanticsTest.kt | No multi-select or bulk-edit UI. | none stated |
| F-028 | Possible duplicate warning | IN | Partial | FindPossibleDuplicates UseCases.kt:404 | - | Not surfaced anywhere; no test found for the warning path itself. | none stated |
| F-029 | Filters: type, accounts, categories, dates, instalments, Gam3ya | IN | Not started | No query/filter layer in data or domain | - | Depends on F-020's list surface. | F-020 |
| F-030 | Search | IN | Not started | No search query in Daos.kt or LedgerStore.kt | - | Depends on F-020's list surface. | F-020 |
| F-033 | Per-transaction paid-via account (pay-later parent) | IN* | Partial | AddCardPurchase UseCases.kt:386; liability posting in Posting.kt; CardStatements.kt | - | No paid-via selector in any form. | none stated |
| F-034 | Notes, auto category suggestion, auto icon by name | IN | Not started | No suggestion or icon-scoring code in main | - | Notes exist only as a field where the engine needs one; the suggestion behaviour does not exist. | none stated |
| F-040 | Category tree, colour, icon, reorder | IN | Partial | AddCategory UseCases.kt:192; CategoryKind; Categories in Model.kt | - | No category screen, no tree editing, no reorder. | none stated |
| F-041 | Default subcategory seed | IN | Not started | Held by Owner instruction | - | Deliberately not built. Do not start without a new instruction. | none stated |
| F-042 | Budgets by category, monthly or custom period | IN* | Partial | Budgets.kt | BudgetsTest.kt | No budget screen. | none stated |
| F-043 | Roll-over of unused budget | IN* | Partial | Budgets.kt | BudgetsTest.kt | Roll-over behaviour not confirmed as implemented; unverified. | none stated |
| F-044 | Budget pacing and safe-to-spend daily allowance | IN* | Partial | Budgets.kt; Outlook.kt reserve logic | - | No pacing surface; the daily allowance is not a user-visible number yet. | none stated |
| F-045 | Budget alerts (notification at thresholds) | IN | Not started | No notification code in main | - | Needs notification channels first (F-128). | F-128 |
| F-046 | Savings goals: target, date, monthly target, contributions, withdrawals | IN* | Partial | Goals.kt | GoalsTest.kt | No goal screen. | none stated |
| F-060 | People you lent to or borrowed from, with folders | IN | Partial | Debts.kt | DebtsTest.kt; DebtPersistenceTest.kt | Folders not confirmed; no people screen. | none stated |
| F-061 | Lent/borrowed entries: amount, due date, reminder, notes, currency | IN* | Partial | Debts.kt | DebtsTest.kt | Reminder absent; no entry screen. | none stated |
| F-062 | Partial payments and collections, history, overdue flag | IN* | Partial | Debts.kt | DebtsTest.kt | Overdue flag not confirmed; no surface. | none stated |
| F-063 | Debts hub: All, owed to me, I owe, loans | IN | Not started | No debts screen | - | Depends on the debts list surface. | none stated |
| F-064 | Loans: principal, dates, percent or fixed interest, three interest timings | IN* | Partial | Loans.kt:30 InterestTiming SPREAD_EVENLY/ALL_FIRST/ALL_LAST; Loan :56 | LoansTest.kt | No loan screen. | none stated |
| F-065 | Loan payments, edit, delete, skip, early payoff | IN* | Partial | payLoan Loans.kt:189; payoffLoan :241 | LoansTest.kt | Skip not confirmed; no screen. | none stated |
| F-066 | Loan principal received row, interest counted as expense | IN* | Partial | disburseLoan Loans.kt:79; recogniseLoanInterest :149 | LoansTest.kt | No screen; correctness covered by tests. | none stated |
| F-067 | Loan reminders | IN | Not started | No notification code in main | - | Needs F-128. | F-128 |
| F-068 | Card instalment plans: price, down payment, fee, count | IN* | Partial | createInstalmentPlan Instalments.kt:75; recogniseInstalmentFee :185 | InstalmentsTest.kt | No plan-creation screen. | none stated |
| F-069 | Instalment skip/pay progress, early settlement, commitments view | IN* | Partial | payInstalment Instalments.kt:234; payableOutstanding :222 | InstalmentsTest.kt | Skip and early settlement not confirmed; no screen. | none stated |
| F-070 | Card statement view, available credit after instalments, settle card | IN* | Partial | CardStatements.kt; CardStatementScreen.kt; SettleCard UseCases.kt:566; SettleFlow.kt; GetCardStatement :617 | CardStatementsTest.kt, SettleFlowTest.kt, CardStatementScreenshotTest.kt | Available credit after instalments not confirmed on the screen; statement view and settle are the closest thing to Done in this map. | none stated |
| F-071 | Certificates / term deposits with yield and early redemption | IN | Not started | DEPOSIT kind exists, Model.kt:12; Importer.kt parses legacy certificate rows only | - | No engine, no screen. | none stated |
| F-072 | Recurring payments and bills: frequency, auto-pay, skip, history | IN* | Partial | RecurringSeries.kt | RecurringSeriesTest.kt | No screen; auto-pay not confirmed. | none stated |
| F-073 | Recurring transfers | IN | Partial | RecurringSeries.kt covers series creation; transfer linkage not confirmed | - | Unverified; no screen. | none stated |
| F-074 | Upcoming 7 / 45 day commitments | IN | Partial | Outlook.kt Commitment :130; project :184 | OutlookTest.kt | No surface. | none stated |
| F-080 | Circles: amount, members, frequency, turn order | IN* | Partial | Gam3ya.kt; Entities.kt | Gam3yaTest.kt | No circle screen. | none stated |
| F-081 | Mark contribution paid creates exactly one transaction; un-mark reverses | IN* | Partial | Gam3ya.kt | Gam3yaTest.kt | Engine only; no screen. | none stated |
| F-082 | Payout received, payout log, undo, edit | IN* | Partial | Gam3ya.kt | Gam3yaTest.kt | Log and undo surfaces absent. | none stated |
| F-083 | Skip a period, missed and partial contributions | IN | Partial | Gam3ya.kt | Gam3yaTest.kt | No screen; skip semantics unverified. | none stated |
| F-084 | Gam3ya reminders and auto-pay | IN | Not started | No notification code in main | - | Needs F-128. | F-128 |
| F-100 | Outlook: payday to payday cash plan, scenarios, reserve | IN* | Partial | Outlook.kt Scenario :137, OutlookEngine.project :184; ExpectedIncome :26; registerExpectedIncome :52 | OutlookTest.kt, ExpectedIncomePersistenceTest.kt | No outlook screen. | none stated |
| F-101 | Financial calendar | IN | Not started | Dates.kt only; no calendar surface | - | Depends on the commitments and recurring layers being surfaced. | none stated |
| F-102 | Insights and statistics: category pie, monthly trend | IN | Partial | Reporting.kt: ReportPeriod, spendingReport, monthlyTrend, CategorySlice, MonthTotal | ReportingTest.kt | Engine and surface are in place: a period's spending split by category in descending order, income beside it, a month-by-month trend, with an edit neutral in every period and a delete cancelling from its own date; InsightsScreen draws the pie, the legend with shares and the six-month trend, in both languages, and a category drills into its own months. Opening the transactions behind a slice still waits on F-020's list surface. | none stated |
| F-103 | Yearly analysis | IN | Partial | InsightsView.kt: YearInsights, buildYear; InsightsScreen.kt year mode | InsightsViewTest.kt, InsightsScreenTest.kt | The year is a second span on the Insights screen rather than a new destination: the month/year switch, the year's spending and income, its categories, the twelve month bars, and F-104's average, median and savings rate over the same months. A year still in progress counts only the months that have happened, in its totals as well as its averages, so the total, the average and the bars always cover the same months. Savings rate is absent rather than 0% when no income is recorded. | F-102 |
| F-104 | Median and average spend, savings rate with a documented denominator | IN (new) | Partial | Reporting.kt: spendingStats, SpendingStats | ReportingStatsTest.kt | The aggregation is in with its denominators documented in the code and asserted in the tests: the average and the median are over the months the caller lists, with an empty month counted as a zero, and the savings rate divides by the income recorded in those months and is absent rather than zero when there is none. No surface yet. | F-102 |
| F-106 | Excel export | IN | Not started | No export code; KoshariBackup exports JSON only, Backup.kt:106 | - | Needs a writer and a share flow. | none stated |
| F-107 | PDF statement export | IN | Not started | Nothing in main | - | Needs a renderer and a share flow. | none stated |
| F-108 | CSV export | IN (new) | Not started | No CSV writer in main; KoshariBackup exports JSON only, Backup.kt:106 | - | Needs a CSV writer, a share flow and a column contract (depends on F-020's list surface). | F-020 |
| F-120 | Theme: system, light, dark, AMOLED | IN | Done | ThemeChoice and isDarkTheme, settings/AppSettings.kt:17; persisted store, settings/SettingsStore.kt:31; three schemes with AMOLED as dark plus a black background and surface, ui/theme/KoshariTheme.kt:25; selector, ui/SettingsScreen.kt:42; applied at the root, MainActivity.kt:44 | AppSettingsTest.kt, SettingsStoreTest.kt, SettingsScreenTest.kt | none | none stated |
| F-124 | Language, number format, week start, default currency, hide balance | IN | Partial | Per-app locale in settings/SettingsLocales.kt:21 (LocaleManager on API 33+, resources in attachBaseContext below); Digits read by ui/MoneyText.kt:29; WeekStart with startOfWeek, settings/AppSettings.kt:71; hideBalance masks every amount, ui/MoneyText.kt:26; currency stated as EGP-only rather than chosen, ui/SettingsScreen.kt:134 | AppSettingsTest.kt, SettingsStoreTest.kt, SettingsScreenTest.kt, DisplaySettingsTest.kt | Week start is stored and has a tested helper, but no weekly surface reads it until the calendar (F-101); the currency is fixed by P-12 rather than chosen. | none stated |
| F-125 | Onboarding | IN | Done | First-run screen with language and theme, ui/OnboardingScreen.kt:36; onboardingDone gate in ui/KoshariApp.kt:53 | OnboardingTest.kt, SettingsStoreTest.kt | none | none stated |
| F-126 | Customisable Home dashboard | IN | Not started | KoshariApp.kt has a fixed shell | - | Deliberately after the transaction surface exists. | none stated |
| F-127 | Customisable bottom navigation | IN | Not started | Held by D-020: temporary Accounts/Statements navigation stays | - | Do not pull forward. | none stated |
| F-128 | Haptics, daily reminder, notification channels | IN | Partial | Daily reminder on/off and time in AppSettings.kt:60, persisted in SettingsStore.kt:31; the schedule rule (next occurrence strictly after now, one-shot re-armed by the worker) in reminders/DailyReminderScheduler.kt:41 and reminders/DailyReminderWorker.kt:20; channel and notification in notifications/KoshariNotifications.kt:31, created on every start, MainActivity.kt:60; POST_NOTIFICATIONS requested when the reminder is switched on, MainActivity.kt:47; haptics gate in ui/Haptics.kt:22, used at the shell's navigation ui/KoshariApp.kt:79, the settings switches ui/SettingsScreen.kt:119 and the onboarding's Start ui/OnboardingScreen.kt:92 | DailyReminderSchedulerTest.kt, KoshariNotificationsTest.kt, HapticsTest.kt, AppSettingsTest.kt, SettingsStoreTest.kt, SettingsScreenTest.kt | Haptics are wired at navigation, the settings switches and Start, not yet at the form save and error moments; one channel exists, and the alerts that will use the others (F-045, F-067, F-084) are not built. WorkManager's own enqueue is not unit-tested: the decision it is handed is. | F-045, F-067, F-084 |
| F-130 | JSON backup, encrypted backup, selective backup, restore, undo | IN* | Done | KoshariBackup container, export and restore Backup.kt; selective groups and the group promise restore enforces, Backup.kt; the app's file side, restore into a temporary database, kept ledger and undo, BackupService.kt; the screen, ui/BackupScreen.kt; reached from Settings, ui/KoshariApp.kt | BackupTest.kt, BackupExpectedIncomeTest.kt, BackupSelectiveTest.kt, BackupServiceTest.kt, BackupScreenTest.kt; both locales rendered in BackupScreenTest.kt | A restore replaces the database file and the app reopens it; the restored data is not merged into an existing ledger, which is what the container's empty-target rule requires. Expected income can only be left out of a selective backup while nothing has been confirmed, because a confirmation is a ledger event; the export refuses rather than writing a file that could not be restored. A restore that has not been kept or undone blocks the next one, because the next would overwrite the ledger being kept. The recovery that puts a ledger back after a failed file copy is a guard on an I/O failure and is not exercised by a test. | none stated |
| F-131 | Scheduled auto-backup to a chosen local folder | IN | Not started | Nothing in main | - | Depends on F-130's screen and the storage-access flow. | F-130 |
| F-132 | Importer for the legacy backup format | IN | Partial | Importer.kt; LegacyBackup.kt | ImporterTest.kt (524 lines) | Engine only; no import screen. | none stated |
| F-138 | Diagnostics | IN | Not started | Ledger.integrityCheck Ledger.kt:495 exists as an engine check; no diagnostics surface | - | Needs a screen and a report format. | none stated |

Evidence is cited as file and line in the module that owns it. Test names are the tests that exercise the behaviour today; a dash in the test column means no test exercises that row.

The Dependencies column records only dependencies the row's own evidence states. Where it says "none stated", the evidence does not name one; that is not a claim that the feature has no dependency, only that this map does not assert one.

## Not part of the inventory

These two rows are Koshari's own additions. They are not rows in the pack's inventory and are not part of the 67 above. They are listed so a reader can account for the motion layer and the CI gates, both of which exist and are tested.

| ID | Feature | Class | Status | Implementation and persistence evidence | Tests | Remaining gap | Dependencies |
| --- | --- | --- | --- | --- | --- | --- | --- |
| F-139 | New in Koshari: shared motion layer and transition host | repo | Done | ui/motion: Motion.kt, MotionPress.kt, MotionTransform.kt, MotionHost.kt, MotionBoundsRegistry.kt | MotionPressTest.kt, MotionHostTest.kt; MotionLaneTest.kt on API 36 in two locales | Complete for the surfaces that exist. | none stated |
| F-140 | New in Koshari: CI gates (verify, smoke, motion lane, benchmark) | repo | Done | .github/workflows/ci.yml; ci/*.sh; the CI workflow and its scripts | - | Benchmark measurement-integrity findings are fixed in ci/benchmark.sh and proved by ci/benchmark-selftest.sh in the verify job. | none stated |

## What this map does not do

- Status was decided by reading the tree at the as-of commit: use cases, engine files, persistence, screens and tests. Acceptance criteria were not traced line by line against a running app, so a row marked Partial may contain a sub-item that is in fact complete.

- Where a sub-item could not be confirmed from the tree, the row says unverified rather than claiming it either way. Those rows are F-004 (parent link), F-025 (cross-account split), F-043 (roll-over), F-060 (folders), F-062 (overdue flag), F-065 (skip), F-069 (skip and early settlement), F-070 (available credit after instalments), F-072 (auto-pay), F-073 (transfer linkage), F-083 (skip semantics) and F-130 (encrypted and selective backup).

- Two rows record a hold rather than a plan: F-041 (default subcategory seed) is held pending a new Owner instruction, and F-127 (customisable bottom navigation) is held by D-020, which keeps the temporary Accounts and Statements navigation.

- This is a status document, not a schedule. It states what exists; sequencing is ruled separately.
