# DR-008 The CSV column contract for a transaction export

> **Status: open, sent to the Director for its own ruling.** The Owner has ruled on the five financial elements (section 9); the four he kept stand exactly as this packet drafted them, and the fifth, the category, he specified as three named levels. One question is left to the Director, and it is the only one: what the file does with a category deeper than the three levels the Owner named (section 3.2). Nothing in this packet is a final ruling until it appears in `decisions.md` as a `D-###` entry, and no export work starts before then (D-075).

## What a reader of the file must be able to know without guessing

Four things the file itself has to carry, because a reader may hold the file and nothing else:

1. **Do not add a category leg to account legs.** Legs of one event sum to zero, so a category leg carries the opposite sign to the account leg beside it; adding the two columns together gives a figure that means nothing. This is stated in the contract as a rule and repeated here so no reader has to infer it from the arithmetic.
2. **A row marked `excluded_from_totals = TRUE` is exported and marked, not dropped.** Its account's balance is out of the app's totals (D-047) and its spending is still in its category. It is in the file because the ledger holds it; it is marked so a reader who sums balances can leave it out on purpose.
3. **The category is written as three levels in three columns, and the levels are the category tree's, not a fixed vocabulary.** A category shallower than three levels leaves the deeper columns empty; a category deeper than three levels has no column of its own and is written as a path in the third.
4. **Which version of this contract produced the file**, so an older file is never read under a newer contract.

## What the category model on main supports, checked rather than assumed

The contract's three levels are a naming of the model's tree, and the model is not a three-level model:

- `Category` carries `id`, `name`, `kind` and `parentId: String?` (`core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Model.kt:101` at `3536b8c`). A category points at its parent, so the structure is a **self-referential tree with no depth cap**.
- `AddCategory` (`domain/src/main/kotlin/com/instinctappsv8/koshari/domain/UseCases.kt:295` at `3536b8c`) requires only that a named parent exists and has the same `kind`. It does not refuse a parent that is itself a child, so a child of a child is accepted by the domain.
- The importer writes `parentId` from the CSV's `parent_id` column (`core-importer/.../Importer.kt`), and the transaction filter flattens the tree with a queue rather than at a fixed depth (`app/.../ui/AllTransactionsView.kt`), so neither path imposes three levels.
- The app's own category-creation path, the entry form (`app/.../ui/EntryFlow.kt`, D-030), creates top-level categories only: it offers no parent picker. So today a user of the app produces depth-one categories, while the model, the importer and the view all accept deeper ones.

**What that means for the file.** Three named columns describe a tree of arbitrary depth. Levels one, two and three are written in their own columns. A category at depth four or deeper has no column of its own and appears inside the third column as a descendant path (section 3.1). That is a decision about this file, not about the model, and the Director is asked to confirm it or choose another of the options in section 3.2.

- Status: open
- Opened: 2026-12-11
- Requested by: Instinct
- Approval class: Director for the file's shape and vocabulary, and for the depth question in section 3.2. The five financial elements in section 3.1 were Owner class ("financial policy", `docs/decision-packets/README.md`) and the Owner has ruled on them; his ruling is recorded in section 9.
- Authority required: Director, approval within established boundaries (D-012), for the column contract as a whole; Owner for anything that fixes financial meaning or accounting policy rather than how a value is written out.
- Related: F-108 (CSV export, now LATER), F-106, F-107, DR-007, D-075, D-047; the model in `core-ledger/.../Model.kt` and `core-money/.../Money.kt`
- Ruling: Owner, 11 December 2026, on the five financial elements (section 9). Director: none yet.

## 1. Decision requested

Fix the column contract for the CSV transaction export: the row unit, the column list and order, the headers, the representation of amounts, dates, text and identifiers, how the append-only ledger's reversals appear in the file, and how the category tree is written into a fixed set of columns.

The Owner has ruled on the financial elements. What remains for the Director is the shape, and inside it one question the model makes unavoidable: **what happens to a category at depth four or deeper** (section 3.2). Deciding the contract now, while no export exists, is the point: the first implementation must not decide it by accident.

## 2. Context and why now

D-075 moved F-106 (Excel), F-107 (PDF) and F-108 (CSV) out of 1.0 and, in the same ruling, said that deferring the contract means no contract is approved, not that the first implementer decides: the proposed CSV contract goes to the Director as its own ruling before any export work.

There is no CSV, XLSX or PDF writer in the tree today. The only export is the JSON backup (`KoshariBackup.export`). `docs/03-architecture.md` fixes the technology (a small in-house writer, no Excel library), so the open question is content.

The content question is not "which columns". It is **what a row is**, because the ledger does not store one row per transaction:

- A `LedgerEvent` carries `effectiveDate`, `createdAt`, `kind`, `groupId`, an optional `reversesEventId`, a note, a source, and a list of `LedgerLeg`.
- A `LedgerLeg` posts to exactly one of an account or a category, with a signed `Money` amount. Legs of an event sum to zero.
- A transfer is one event with two account legs (-100 and +100). A split expense is one event with several account legs and several category legs. An edit is a `REVERSAL` event plus a new event, and the reversal names the event it reverses.
- A deleted entry posts reversals and moves to trash; the original events stay in the trail, reversed.

So a row per event cannot carry "the account, the category and the amount", because an event may have several of each. A row per leg can. That choice, and the four that follow from it, are settled by the Owner's ruling; the rest is spelling, plus the depth question.

## 3. Options and consequences

### 3.1 The contract as ruled, with each financial element named

Marked **FINANCIAL** where the element fixes financial meaning or accounting policy rather than only how a value is written out. Each of the five was ruled by the Owner on 11 December 2026 and stands as drafted, except the category, which he specified.

**Row unit. FINANCIAL, ruled, stands as drafted.** One row per leg, not per event.
Why financial: a transfer's two legs are -100 and +100, so a reader who sums the amount column gets zero for a movement of money, and a reader who does not pair legs by group cannot tell which rows are one action. An event-level row would have to pick one account, one category and one amount out of several, and no total computed from it would match the app's.

**Columns, fixed order, English headers.**

```
event_id, leg_id, group_id, effective_date, created_at, kind, source,
account_id, account, category_id, parent_category_folder, main_category, subcategory,
amount_minor, currency, note, reverses_event_id, excluded_from_totals, contract_version
```

- `event_id` is the row's own event, so `reverses_event_id` can be matched to a row in the same file. `leg_id` identifies the row within its event.
- `group_id` ties the legs and events of one user action together: it is a join key for finding the two halves of a transfer or the parts of a split. It is not the unit of a line, because a reversal copies its original's `group_id`, so collapsing rows by `group_id` alone would merge an entry with the reversal that undid it.
- `kind` is the event kind (`OPENING_BALANCE`, `EXPENSE`, `INCOME`, `TRANSFER`, `TRANSFER_FEE`, `ADJUSTMENT`, `REVERSAL`); `source` is the event source (`MANUAL`, `RECURRING`, `IMPORT`, `ADJUSTMENT`).
- `account_id` and `account` are the stable identifier and the name as the app draws it; `category_id` is the identifier of the category the leg posts to, and the three level columns carry its name path. Both are written because names are not unique: two accounts can both be called `Visa`, and their rows would be indistinguishable by name alone. The account pair is empty on a category leg and the category columns are empty on an account leg, as a transfer's account legs carry no category.

**Amounts. FINANCIAL, ruled, stands as drafted.** `amount_minor` is the signed amount in whole minor units (piastres), as an integer with no decimal point, no thousands separator and no currency symbol; `currency` is the ISO-4217 code on every row (`EGP` in 1.0).
Why financial: it is the arithmetic unit of every figure in the file. The ledger stores whole minor units (`Money.minor: Long`), so an integer column is the only representation that cannot lose a piastre in a spreadsheet; a formatted decimal read as a floating-point number can, and the column then sums to a total that differs from the app's. Writing the code separately means no cell ever mixes a number with a symbol, and no reader has to guess the currency of a file it found on a disk.

Alternatives considered and not adopted: a decimal major-unit string (`"123.45"`), which is human-readable and invites float rounding; separate `debit` and `credit` columns, which cannot express a negative adjustment without a rule about which column it belongs in.

**Signs. FINANCIAL, ruled, stands as drafted.** One signed amount column. Account legs carry the sign of the movement as the ledger stores it; category legs carry the opposite sign, because legs of an event sum to zero.
Why financial: the sign is the direction of money movement, and it decides what a reader's `SUM` means. **A reader must not add a category leg to account legs**: the contract says so on its face, in those words, rather than leaving the reader to discover that a whole file sums to zero.

**Reversals and deletions. FINANCIAL, ruled, stands as drafted.** A reversal is its own row: `kind = REVERSAL`, the negated amount, and `reverses_event_id` naming the event it reverses. A deletion is the same thing with no replacement event beside it. Nothing is rewritten or omitted to make the file look tidier.
Why financial: the ledger is append-only and an edit is a reversal plus a new event, so an edited entry appears twice with opposite signs, and a deleted entry appears reversed. A reader who ignores `reverses_event_id` will see a gross total inflated by the original; a reader who pairs it gets the net. Both readings are available only if the reversal is in the file. Dropping reversals would make the export disagree with the ledger it came from.

**Accounts outside totals. FINANCIAL, ruled, stands as drafted.** Every leg is exported. An account flagged as excluded from totals (D-047) is marked in the file, and its rows are not dropped. The column is `excluded_from_totals`, present on every row, values `TRUE` and `FALSE`; the ledger field behind it is `Account.excluded`.
Why financial: D-047 keeps an excluded account's balance out of totals while leaving every event where it is, and an expense paid from it still counts in its category. Dropping those rows would silently remove spending from a file the user believes is their ledger; keeping them unmarked invites a reader to count a balance the app deliberately excludes.

**The category, in three named levels. FINANCIAL, ruled by the Owner, and the one element he changed.** The category is exported in three levels, each in its own column, in his words: **parent category folder**, **main categories**, **subcategories**. In the file they are `parent_category_folder`, `main_category`, `subcategory`, in that order, beside `category_id`.

How the three columns map onto the model's tree, deepest-last:

| Category's place in the tree | `parent_category_folder` | `main_category` | `subcategory` |
| --- | --- | --- | --- |
| Level 1 only | empty | the category's name | empty |
| Level 2 (child of a level 1) | empty | the parent's name | the category's name |
| Level 3 | the root's name | the middle category's name | the category's name |
| Level 4 or deeper | the root's name | the second level's name | the path from level three down to the category, joined by `" > "` |

- The columns are names, not identifiers: `category_id` is the identity, and the three columns exist so a reader can group and pivot without the app. Two categories with the same name in different branches are told apart by `category_id`, and by their level columns where they differ.
- A cell is empty, never `null`, never a placeholder, when that level does not exist for the row.
- **A category at depth four or deeper has no column of its own.** It appears in the `subcategory` cell as a path from level three down, so no information is lost and no row is dropped, and a reader who splits on `" > "` sees the depth the app itself shows. This is the part the Director is asked to confirm or replace; section 3.2 gives the alternatives and what each costs.
- The names are the user's own category names as stored, in the language they were entered in, not translated and not normalised. Renaming a category changes the file produced after the rename and does not rewrite a file already produced.

**Dates and times. Not financial: representation only.**
- `effective_date` is the stored effective date, a calendar date with no zone, written `YYYY-MM-DD`: the day the money moved as the user recorded it.
- `created_at` is the stored instant, ISO-8601 in UTC with a trailing `Z`. The ledger stores no event-time zone, so the export claims no local time of day and invents none; a reader who wants a local time renders the instant in their own zone.

**Text, encoding, quoting. Not financial: representation only.**
- UTF-8 with a byte-order mark, so Excel opens Arabic notes and Arabic category names correctly; RFC 4180 quoting and escaping; `CRLF` line endings; one header row, English headers, not localised.
- `note` is the note as written, with newlines preserved inside quotes and absent notes written as empty, never as `null` or a placeholder.
- A category name containing the path separator `" > "` is quoted and kept as written; the file does not escape it, and the contract tells the reader what the separator is.

**Scope of the file. Not financial: scope only, and already settled by D-075.** The file is the ledger: one export of the events in the requested date range. It carries no budget rows, no account balances, no plan or circle rows, and no totals row. A totals row would be a computed figure in a file of stored ones, and it would have to choose a rule (net of reversals, in or out of excluded accounts) that belongs to a report, not an export.

**Contract version. Not financial: representation only.** `contract_version` is a column on every row, `1` for this contract, so a file carries the version that produced it and an older file is never read under a newer contract. A column rather than a separate document, because a file copied on its own must still say which contract it follows. If the Director's answer to section 3.2 changes the category columns, the version this packet describes becomes `1` as answered, and no `1` file is ever produced under two different shapes.

### 3.2 The one open question: a category deeper than three levels

The Owner named three levels. The model has no cap. Today the app's own creation path makes only top-level categories, but the importer and the domain accept deeper ones, so a file can contain one. Three options, with what each costs:

1. **Option A: three columns, and depth four or deeper folded into `subcategory` as a path.** Every row is exported, nothing is lost, and the shape stays fixed at three level columns. The cost: a reader who wants one level per column gets a path in the third and has to split it, and a category renamed so that its path separator appears in a name makes that cell ambiguous for a naive splitter, which is why the contract tells the reader what the separator is.
2. **Option B: three columns, and a row whose category is deeper than three levels is refused at export, with the refusal reported to the user.** The file never contains a shape the columns cannot express. The cost: a user with a four-level tree cannot export at all, and an export that refuses on one row is worse than a file that carries the row, because the user's only remedy is to restructure their categories.
3. **Option C: one `category_path` column instead of three level columns, carrying the whole path from the root, joined by `" > "`.** One column always holds the truth at any depth and no information is ever folded. The cost: it departs from the Owner's three named columns, and every reader who wants levels must split the string themselves; it also puts the Owner's naming back in question, which is why it is not recommended.

## 4. Instinct's recommendation

Adopt the contract as section 3.1 states it, with **Option A** for the depth question: three named level columns as the Owner specified, and a deeper category written in the `subcategory` cell as a path. It is the only option that keeps the Owner's three columns, exports every row, and loses nothing; its cost is a documented separator in one cell, which the contract states on the file's face.

The four elements the Owner kept as drafted are already the ones whose sums match the ledger's own: integer minor units with the currency code, one signed amount column with the sign rule written down, one row per leg, reversals and deletions as their own rows, and excluded accounts exported and marked. Every element that is a matter of taste (headers, order, encoding, quoting, date format) is stated once so no later argument is needed.

## 5. Independent reviewer findings

None yet. This packet is opened with no review taken on it; the verdict for each head is posted on the pull request that carries the packet, and the verdict on the head that merges is the one recorded there rather than copied into the file it reviews. Findings from the review partner and from those verdicts are dispositioned in their own threads on the pull request.

## 6. Evidence

- `core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Model.kt` at `3536b8c`: `Category.parentId` (:101-113), `LedgerEvent`, `LedgerLeg`, `EventKind`, `EventSource`, `Account.excluded`.
- `domain/src/main/kotlin/com/instinctappsv8/koshari/domain/UseCases.kt` at `3536b8c`: `AddCategory` (:295), which requires an existing parent of the same kind and no more.
- `app/src/main/java/com/instinctappsv8/koshari/ui/EntryFlow.kt` at `3536b8c`: `createCategory` (:96-107), the app's only category-creation path, which offers no parent.
- `app/src/main/java/com/instinctappsv8/koshari/ui/AllTransactionsView.kt` at `3536b8c`: the category tree flattening (:179-204, :281), which walks parents with a queue rather than at a fixed depth.
- `core-importer/src/main/kotlin/com/instinctappsv8/koshari/importer/Importer.kt` at `3536b8c`: `parentId` read from the CSV and cleared when the parent is not in the same file (:92-97).
- `core-money/src/main/kotlin/com/instinctappsv8/koshari/money/Money.kt` and `Currency.kt`: `Money.minor: Long`, `Currency.code`, EGP 2 decimals.
- `core-ledger/.../Posting.kt` and `Splits.kt`: the legs-sum-to-zero posting rule and split legs.
- `docs/decision-packets/DR-007/packet.md` section 3: the sketch this packet turns into a contract.
- `decisions.md` D-075: the deferral and the instruction to bring the contract as its own ruling. D-047: excluded accounts.

## 7. Risks, assumptions, unknowns

- The contract is fixed without the feedback of real use. A version bump before it ships is cheap; a change after users have files is not.
- A reader may still ignore `reverses_event_id` and double count. The file cannot prevent that; it can only make the reversal present and named.
- The depth question is answered for a tree the app does not currently let users build. If the app later offers sub-category creation, the answer matters more, not less, and Option A is the one that keeps working then.
- Assumed: the export is of the ledger only. If a ruling later wants budgets or balances in the same file, that is a new column set and a new packet.
- Assumed: 1.0 writes `EGP` only (P-12), and the currency column is written on every row anyway so a later multi-currency file needs no format change.
- Rollback: nothing is built on this contract yet, so withdrawing or superseding it costs nothing but the packet.

## 8. Existing rulings touched

D-075 is the authority for bringing this packet and is not changed by it. D-047 (excluded accounts) is not changed: the contract records it in a file, it does not reinterpret it. P-01, P-02, P-03, P-12 and P-18 are the ledger rules the contract follows. No ruling is superseded.

## 9. Ruling (fill when answered)

**Owner, 11 December 2026, conveyed to Instinct by Main in its message of 11 December 2026 at 09:44 EET.** In his words as relayed: remove suggestions 1, 2, 4 and 5, keep 3 as it is; asked whether that meant the four stay as the packet drafted them or leave the contract, he answered that they stay as the implementer drafted them. The one change is 3: the category is exported in three levels, each in its own column, named parent category folder, main categories, and subcategories. He raised a decimal representation and withdrew it himself.

What that means in the contract: integer minor units with the currency code, the signed amount column with the sign rule, one row per leg, reversals and deletions as their own rows, and excluded accounts exported and marked all stand exactly as drafted. The category becomes three named level columns.

**Director: not yet ruled.** The question in section 3.2 is the one that needs his word before any export work starts. When he rules, the ruling is recorded in `decisions.md` as a `D-###` entry and this section links it; the packet is not a second record of the ruling.
