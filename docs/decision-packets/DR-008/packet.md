# DR-008 The CSV column contract for a transaction export

> **Status: answered.** The Director ruled on 11 December 2026, and the ruling is recorded in `decisions.md` as D-079. This packet points at that entry and does not restate it. The Owner's five financial elements stand as section 9 records them, and the Director's ruling answers the depth question in section 3.2 as option D, adds `root_category_id`, and fixes the version-1 header and its order. No export work starts under this packet alone: the ruling approves no implementation (D-075).

## What a reader of the file must be able to know without guessing

Three facts the file itself carries, and one rule it points to, because a reader may hold the file and nothing else. The file can carry a value in a cell; it cannot carry a sentence, and the one rule below is the one that needs a sentence:

1. **Do not add a category leg to account legs.** Legs of one event sum to zero, so a category leg carries the opposite sign to the account leg beside it; adding the two columns together gives a figure that means nothing.

   **This one is not carried by the file, and the packet does not pretend otherwise.** The column layout has no field for a warning, and this contract does not add one: a prose line above the header would break the single-header RFC 4180 shape that 3.1 defines, and a warning repeated in a cell on every row would be a value that is not a leg. What the file carries instead is the pointer: the header row and its column order are the version's own identity, and `contract_version` on every row names the contract the reader must consult, where this rule is written. The columns also carry the evidence the rule is about, because a category leg has empty account columns and the opposite sign to the account leg beside it. A reader who sums the amount column without reading the contract can still get zero; the file cannot stop that, and the packet says so rather than claiming the file enforces it.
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

- Status: answered, by D-079
- Opened: 2026-12-11
- Requested by: Instinct
- Approval class: Director for the file's shape and vocabulary, and for the depth question in section 3.2. The five financial elements in section 3.1 were Owner class ("financial policy", `docs/decision-packets/README.md`) and the Owner has ruled on them; his ruling is recorded in section 9.
- Authority required: Director, approval within established boundaries (D-012), for the column contract as a whole; Owner for anything that fixes financial meaning or accounting policy rather than how a value is written out.
- Related: F-108 (CSV export, now LATER), F-106, F-107, DR-007, D-075, D-047; the model in `core-ledger/.../Model.kt` and `core-money/.../Money.kt`
- Ruling: Owner, 11 December 2026, on the five financial elements (section 9). Director, 11 December 2026, on the file's shape, the depth question in section 3.2 and the root identity, recorded as D-079.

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

### 3.1 The contract as drafted, with each financial element named

> **This section is the proposal as it was put, not the version-1 contract.** The Director ruled on it in D-079, which adds `root_category_id` immediately after `category_id`, fixes the header and its order, and makes the third level column reversible by escaping, so the header below and the sentence in the escaping bullet that says the file does not escape the separator are both superseded. The decision log is the source of truth for the contract; this section is kept as the record of what was proposed and what the Owner ruled in it.

Marked **FINANCIAL** where the element fixes financial meaning or accounting policy rather than only how a value is written out. Each of the five was ruled by the Owner on 11 December 2026 and stands as drafted, except the category, which he specified.

**Row unit. FINANCIAL, ruled, stands as drafted.** One row per leg, not per event.
Why financial: a transfer's two legs are -100 and +100, so a reader who sums the amount column gets zero for a movement of money, and a reader who does not pair legs by group cannot tell which rows are one action. An event-level row would have to pick one account, one category and one amount out of several, and no total computed from it would match the app's.

**Columns, fixed order, English headers.**

```
event_id, leg_id, group_id, effective_date, created_at, kind, source,
account_id, account, category_id, parent_category_folder, main_category, subcategory,
amount_minor, currency, note, reverses_event_id, excluded_from_totals, contract_version
```

- `event_id` is the row's own event, so a reversal can be tied to the event it undoes. `leg_id` identifies the row within its event.
- **A reversal can name an event that is not in the file.** The export covers a date range, and a reversal's effective date is not always its target's. An edit's reversal carries the original's effective date (D-010), so an edit and its reversal stay on the same side of a range boundary. A deletion's reversal carries the date the delete was recorded, which can be later than the original entry's date (`DeleteTransaction` takes that date from its caller), so a range that holds a deletion's reversal can hold nothing of the entry it undoes. An unmatched `reverses_event_id` therefore means the reversed event falls outside the requested range, not that the file is broken. A reader who wants both halves widens the range; the contract does not silently include the target event, because that would make the file disagree with the range the user asked for.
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

**Accounts outside totals. FINANCIAL, ruled, stands as drafted.** Every leg is exported. An account flagged as excluded from totals (D-047) is marked in the file, and its rows are not dropped. The column is `excluded_from_totals`, present on every row, values `TRUE` and `FALSE`.

- On an **account leg** the value is that account's flag, read from `Account.excluded`.
- On a **category leg** the value is `FALSE`, always. A category leg has no account, so there is no flag to read, and `FALSE` is the value that keeps the spending counted: D-047 leaves an excluded account's spending in its category, so a `TRUE` here would remove from a reader's totals exactly the spending the app keeps.
Why financial: D-047 keeps an excluded account's balance out of totals while leaving every event where it is, and an expense paid from it still counts in its category. Dropping those rows would silently remove spending from a file the user believes is their ledger; keeping them unmarked invites a reader to count a balance the app deliberately excludes.

**The category, in three named levels. FINANCIAL, ruled by the Owner, and the one element he changed.** The category is exported in three levels, each in its own column, in his words: **parent category folder**, **main categories**, **subcategories**. In the file they are `parent_category_folder`, `main_category`, `subcategory`, in that order, beside `category_id`.

**Each column holds one fixed tree level, not a position relative to the leaf.**

| Column | Holds |
| --- | --- |
| `parent_category_folder` | the name of the category at **level 1**, the root of its branch |
| `main_category` | the name of the category at **level 2** |
| `subcategory` | the name at **level 3**, and, for a deeper category, the names from level 3 down joined by `" > "` |

So `Food` posted at level 1 is in `parent_category_folder` with the other two cells empty; `Food > Dining > Cafe` has `Food`, `Dining` and `Cafe` in the three columns; and a category four levels deep has its root and second level in the first two columns and `C > D` in the third. The earlier draft of this packet mapped the columns relative to the leaf, which shifted a root category from one column to another depending on how deep the posted category was, and made a pivot on any one column mix a root with a child. That is corrected here.

- **Totals belong to `category_id`, not to a level column.** A level column answers "where in the tree is this row", so a reader who groups by `parent_category_folder` gets everything under one root, including rows whose own category sits at level two or three; a reader who wants one category's total groups by `category_id`. `category_id` is the identity and the level columns are the names, which is why both are written.
- **Root names are not unique, so grouping by a root name can merge two branches.** `AddCategory` refuses a blank name and nothing else, and the category table's only unique index is on `system_key`, so two root categories of the same kind can share a name. A row carries the id of the category it posts to, not of its root, so when two roots share a name the file has no column that separates their branches. Grouping by `category_id` is exact; grouping by a root name is exact only while root names are distinct, and the packet states that rather than implying the name is a key. If the Director wants branch-safe grouping by root, the contract can add a `root_category_id` column, at the cost of one more identifier on every row and one more thing a writer must resolve correctly.
- A cell is empty, never `null`, never a placeholder, when that level does not exist for the row. A level-one category has two empty level cells, which is the truth about the tree rather than a loss.
- **A category at depth four or deeper has no column of its own.** It appears in the `subcategory` cell as a path from level three down. This is the part the Director is asked to confirm or replace; section 3.2 gives the alternatives and what each costs.
- **The path in the third cell is not reversible.** Category names may contain `" > "`, and `AddCategory` refuses only a blank name, so `C > D` as one level-three name and `C` at level three with a child `D` produce the same third cell. CSV quoting does not separate them, and a reader cannot recover the depth from the cell. The export is therefore not lossless for those two shapes, and the packet does not claim it is; `category_id` still tells them apart for a reader who can reach the app, and section 3.2 offers a reversible form as an option for the Director.
- The names are the user's own category names as stored, in the language they were entered in, not translated and not normalised. Renaming a category changes the file produced after the rename and does not rewrite a file already produced.

**Dates and times. Not financial: representation only.**
- `effective_date` is the stored effective date, a calendar date with no zone, written `YYYY-MM-DD`: the day the money moved as the user recorded it.
- `created_at` is the stored instant, ISO-8601 in UTC with a trailing `Z`. The ledger stores no event-time zone, so the export claims no local time of day and invents none; a reader who wants a local time renders the instant in their own zone.

**Text, encoding, quoting. Not financial: representation only.**
- UTF-8 with a byte-order mark, so Excel opens Arabic notes and Arabic category names correctly; RFC 4180 quoting and escaping; `CRLF` line endings; one header row, English headers, not localised.
- `note` is the note as written, with newlines preserved inside quotes and absent notes written as empty, never as `null` or a placeholder.
- A category name containing the path separator `" > "` is quoted and kept as written; the file does not escape it, and the contract tells the reader what the separator is.

**Scope of the file. Not financial: scope only, proposed and not yet ruled.** D-075 defers this contract and approves none; it does not decide that the export is ledger-only or that it is a date range. The file is the ledger: one export of the events in the requested date range. It carries no budget rows, no account balances, no plan or circle rows, and no totals row. A totals row would be a computed figure in a file of stored ones, and it would have to choose a rule (net of reversals, in or out of excluded accounts) that belongs to a report, not an export.

**Contract version. Not financial: representation only.** `contract_version` is a column on every row, `1` for this contract, so a file carries the version that produced it and an older file is never read under a newer contract. A column rather than a separate document, because a file copied on its own must still say which contract it follows.

- **An empty export carries no value in that column, and the header row is what identifies it.** A date range with no events produces a file of one header row. The header row is therefore part of the contract, not decoration: its column set and order are the version's identity, so a header-only file is identified by its header. The consequence is a rule on later versions: a version that changes what a value means must change the header too, because a header-identical file cannot be told apart from version 1. This packet states that rule rather than adding a marker row, since a marker row would be a row that is not a leg.
- If the Director's answer to section 3.2 changes the category columns, the version this packet describes becomes `1` as answered, and no `1` file is ever produced under two different shapes.

### 3.2 The one open question: a category deeper than three levels

The Owner named three levels. The model has no cap. Today the app's own creation path makes only top-level categories, but the importer and the domain accept deeper ones, so a file can contain one. Three options, with what each costs:

1. **Option A: three columns, and depth four or deeper folded into `subcategory` as a path.** Every row is exported and the shape stays fixed at three level columns. The cost, stated as a loss rather than a formatting wrinkle: the third cell is not reversible. A name containing `" > "` and a deeper branch with the same names produce identical cells, and no reader, careful or naive, can recover the depth from the cell. Rows are all present; the distinction between those two shapes is not.
2. **Option B: three columns, and a row whose category is deeper than three levels is refused at export, with the refusal reported to the user.** The file never contains a shape the columns cannot express. The cost: a user with a four-level tree cannot export at all, and an export that refuses on one row is worse than a file that carries the row, because the user's only remedy is to restructure their categories.
3. **Option C: one `category_path` column instead of three level columns, carrying the whole path from the root, joined by `" > "`.** One column holds the whole path at any depth and no row is dropped. The cost, which is the same loss as Option A and not smaller: the path has no escaping, so a root named `Food > Dining` and a `Dining` child of `Food` produce the same `category_path`, and no reader can tell them apart. It also departs from the Owner's three named columns, and every reader who wants levels must split the string; that is why it is not recommended.
4. **Option D: three columns as in Option A, with the separator escaped inside a name so a path can be read back.** The third cell stays reversible: a `>` inside a name is written `\>`, and a reader who splits on an unescaped `" > "` recovers the levels exactly. The cost: the escaping is one more rule a reader must implement, a cell written by hand can get it wrong, and a name containing a backslash needs its own escape rule, so the contract grows a small grammar where it otherwise had none. It is the only option that keeps the Owner's three columns and makes the path reversible.

## 4. Instinct's recommendation

Adopt the contract as section 3.1 states it, with **Option A** for the depth question: three named level columns as the Owner specified, one fixed tree level per column, and a deeper category written in the `subcategory` cell as a path.

Option A is not lossless, and this recommendation says so: two shapes, a single level-three name containing `" > "` and a level-three name with a deeper child, produce the same cell. If the Director wants that closed rather than documented, Option D below is the one to take, and its cost is a real one for readers who open the file in a spreadsheet.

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

**Director, 11 December 2026: ruled, and recorded as D-079.** The ruling is in `decisions.md` at https://github.com/iammohammedashraf/koshari/issues/3#issuecomment-7617485006, and it answers section 3.2 as option D, adds `root_category_id` immediately after `category_id`, fixes the version-1 header and its order, and restates the section 3.1 terms. This packet is not a second record of it: the decision log is the source of truth, and no export work starts under the ruling alone.

**Director, 12 December 2026: the implementation boundary, recorded as D-083.** The ruling is in `decisions.md` at https://github.com/iammohammedashraf/koshari/issues/3#issuecomment-7655955938, answering Instinct's question at https://github.com/iammohammedashraf/koshari/issues/3#issuecomment-7655813399. It authorises the CSV writer and its contract tests as isolated, non-user-facing groundwork, keeps this packet answered by D-079, leaves D-075 controlling so F-108 stays LATER, and adds the gate that comes before any user-facing surface. It is referenced here as the separate, limited implementation authorisation and is not a second record of it either.
