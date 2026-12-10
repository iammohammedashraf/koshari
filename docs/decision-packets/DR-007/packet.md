# DR-007 Export formats, the CSV column contract, and customisable navigation in 1.0

- Status: draft
- Opened: 2026-12-10
- Requested by: Instinct
- Approval class: Owner
- Authority required: Owner: product direction and scope, per the approval classes in `docs/decision-packets/README.md` and D-012. Both questions change what 1.0 contains or what a user's data looks like when it leaves the app, so neither is Instinct's to settle.
- Related: F-106, F-107, F-108 (export formats), F-127 (customisable bottom navigation); D-020; D-012; PR 259 (F-042, merged before this packet opens)
- Ruling: pending

## 1. Decision requested

Two decisions.

**Question 1.** What the three exports in 1.0 (Excel F-106, PDF F-107, CSV F-108) actually produce, and in particular what the CSV column contract is: what one row represents, which columns it carries and in what order, how dates, amounts and reversals appear, and whether the headers are fixed in one language. The inventory puts all three in 1.0 and names "spec section 6" for CSV, but no document states the contract, so the code that would write it cannot be specified.

**Question 2.** Whether customisable bottom navigation (F-127) is built in 1.0, replaced by a fixed complete navigation bar, or left unbuilt with D-020's two-item placeholder standing. The inventory lists F-127 as IN; D-020 keeps the placeholder until F-127 and forbids any broader customisation ahead of it. Both cannot be true of 1.0 at once without a ruling that says which one 1.0 ships.

## 2. Context and why now

Both questions are load-bearing for the next stretch of Phase 1 and neither is answered anywhere in the repository.

**Exports.** Nothing in the app exports anything today except the backup: `KoshariBackup.export` writes the JSON backup container, and there is no CSV, XLSX or PDF writer in the tree. `docs/03-architecture.md` records the intended approach (a small in-house XLSX/CSV writer, no Excel library; the Android platform PDF API), so the technology is settled and the content is not. What a row means is the whole difficulty: the ledger is append-only and stores events, not transactions. One user action can post several events (a transfer and its fee, a payment and its splits), an edit is a reversal plus a new event, and each event carries an account, sometimes a category, a signed amount in piastres and a note. A spreadsheet reader who is given one row per event will see a transfer twice, once on each account, and will see an edited entry three times. A reader who is given one row per user action gets a clean statement but loses the per-account view the app itself shows. That choice is the contract, and it cannot be discovered later without breaking whatever users build on the file.

**Navigation.** F-127 is in the inventory as IN, and D-020 keeps a temporary two-item Accounts / Statements bar "until F-127" while saying the full customisable system "is not built now" and must not be pre-empted. Every screen added since then has been reached from settings or from a screen that already existed, which works but does not scale: the app now has more top-level surfaces than two. Building customisable navigation properly means a navigation model (which destinations exist, their order, which are hidden), its persistence, a settings surface to edit it, and the interaction with the Home dashboard customisation in F-126, which is a second customisable surface with its own model. That is a feature, not a screen.

Nothing else is blocked by either question: the ledger, budgets, backup, circles and cards work does not depend on the export contract or on the navigation model. What is blocked is the export feature itself and any further screen that needs a top-level home.

## 3. Options and consequences

### Question 1: exports

**Option A: one contract, CSV canonical, the other two reuse it.**
The CSV is the machine-readable export and defines the columns. One row per ledger event, in the order the events were posted, with: an ISO date, an ISO time, the event kind, the account name, the category name where the event has one, the signed amount in piastres, the currency, the note, the group id that ties one user action's legs together, and the id of the event this one reverses when it is a reversal. Headers in English, fixed order, UTF-8 with a byte-order mark so Excel opens Arabic notes correctly. The XLSX writes the same columns with real number and date cells; the PDF statement is the same rows grouped by month with totals.
- Consequence: one contract to document, test and keep stable. A spreadsheet user can pivot by account or by category without double counting if they filter on the kind and group columns, and the reversal column makes an edit auditable.
- Cost: the PDF is a poor fit for a wide row, so the statement shows a subset of the columns; that subset then needs its own line in the contract.
- Risk: this is the most columns, so it is the most to get wrong once and be stuck with.

**Option B: a contract per format.**
CSV stays a flat event list; XLSX carries several sheets (events, categories, accounts) with the reference data alongside; the PDF is a human statement with month totals and no ids.
- Consequence: each file is good at its own job, and the PDF never shows a group id a reader cannot use.
- Cost: three contracts, three sets of tests, and three things to keep consistent when the ledger changes. A user who compares the CSV and the XLSX will find they do not line up row for row, which is its own support burden.
- Risk: divergence. The formats drift, and nothing in CI can catch a CSV and an XLSX disagreeing about the same month.

**Option C: ship the statement first, the machine-readable file later.**
1.0 ships the PDF statement only; CSV and XLSX move to after 1.0.
- Consequence: smallest surface now, and the statement is the file most users actually want.
- Cost: it contradicts the inventory, which marks F-106 and F-108 as IN, so it needs a scope change recorded as such, not a quiet slip.

**Option D: CSV only in 1.0, XLSX and PDF after.**
The contract is settled and shipped in the simplest format, and the other two follow it.
- Consequence: the contract gets exercised by real use before it is frozen into two more writers, and the implementation is small.
- Cost: also a scope change against the inventory, and Excel users get a file that needs importing rather than opening.

### Question 2: navigation

**Option A: F-127 stays unbuilt in 1.0.**
D-020's placeholder stands, new surfaces keep being reached from settings, and F-127 is reconsidered after 1.0.
- Consequence: no navigation model to design, build or test in this stretch, and no risk of a second navigation mechanism.
- Cost: the app's top-level surfaces keep growing behind settings, which is a real usability debt, and it changes F-127 from IN to LATER, which is a scope change and needs saying so.

**Option B: build customisable navigation in 1.0.**
Destinations, order and visibility, a settings surface to edit them, and the persistence that goes with it.
- Consequence: the app gets a home that matches its size, and D-020's placeholder is replaced as D-020 intends.
- Cost: it is the largest of the three. It needs its own design, its own tests, and a decision about how it interacts with F-126's dashboard customisation, which is a second editable surface; two customisable surfaces that do not agree is worse than one fixed one.
- Risk: it delays the exports and everything else queued behind them, and a navigation model built before the screens it must hold are final is likely to be rebuilt.

**Option C: a fixed complete navigation bar in 1.0, customisation later.**
Every top-level destination is reachable from a fixed bar in a fixed order; nothing is user-configurable.
- Consequence: the reachability problem is solved now with a fraction of the work, D-020's placeholder is replaced by something complete, and the customisation model can be designed later with the real screen set in front of it.
- Cost: it is still a scope change against F-127 as written, since F-127 is the customisable version, and it means touching every screen's entry point once now and once again when customisation arrives.

## 4. Instinct's recommendation

This is a read, not a decision, and it is the Owner's or the Director's to overrule.

On Question 1, Option A. The CSV contract is the thing that is hardest to change later, so it should carry everything the ledger knows, including the group id and the reversal link, and the other two formats should reuse it rather than invent their own. It keeps one document, one test set and one answer to "what does the export contain", and it makes the Excel and PDF files checkable against the CSV in CI. Option B is better per format and worse to keep honest.

On Question 2, Option C. A fixed complete bar removes the real problem, that surfaces are buried behind settings, without committing to a customisation model that would be designed before the final screen set exists. If the Owner would rather keep 1.0 as small as possible, Option A is defensible and honest as long as the inventory records F-127 as moved to LATER rather than left saying IN.

## 5. Independent reviewer findings

None. This packet changes no code, and the review gates apply to the pull request that carries it, not to its contents.

## 6. Evidence

- Inventory rows: F-106 Excel export (own small XLSX writer, no library), F-107 PDF statement export (Android platform PDF), F-108 CSV export (IN, new, "spec section 6") in section 1.6, and F-127 customisable bottom navigation (IN) in section 1.7: https://github.com/iammohammedashraf/koshari/blob/851335df45cc850ac580c180a2dc3a2b71525079/docs/01-feature-inventory.md
- Build state for all four rows: https://github.com/iammohammedashraf/koshari/blob/851335df45cc850ac580c180a2dc3a2b71525079/docs/feature-map.md
- Architecture, the intended writers: https://github.com/iammohammedashraf/koshari/blob/851335df45cc850ac580c180a2dc3a2b71525079/docs/03-architecture.md
- The only export in the tree today, the JSON backup: `KoshariBackup.export` in https://github.com/iammohammedashraf/koshari/blob/851335df45cc850ac580c180a2dc3a2b71525079/data/src/main/kotlin/com/instinctappsv8/koshari/data/Backup.kt
- What a row would have to represent, the event model: https://github.com/iammohammedashraf/koshari/blob/851335df45cc850ac580c180a2dc3a2b71525079/core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Model.kt (`EventKind`, `EventSource`, `groupId`, and the rule that an edit is a reversal plus a new event)
- D-020, the navigation placeholder and its conditions: https://github.com/iammohammedashraf/koshari/blob/851335df45cc850ac580c180a2dc3a2b71525079/decisions.md
- D-012, approval classes: same file.

## 7. Risks, assumptions, unknowns

- A shipped CSV column contract becomes an interface. Users will build sheets on it, so changing a column name, an order or a meaning later is a break, and the cost of choosing badly is paid by them. This is the main argument for deciding it deliberately rather than letting the first implementation decide it.
- The assumption behind Option A is that a spreadsheet user can be trusted to filter on kind and group to avoid double counting. If that is wrong, the alternative is a separate transactions-shaped export, which is a fourth format and not in the inventory.
- Amounts: the ledger stores whole piastres. Whether the CSV writes `250000` or `2500.00` is part of the contract, and the two choices are not equally readable to Excel in an Arabic locale. This packet does not settle it.
- Navigation: a fixed complete bar assumes the top-level set is stable enough to fix. If several more top-level surfaces are still coming in this stretch, Option C would be revised once.
- Rollback: neither decision merges anything. If a ruling is later found wrong, the correction is a new D-### that supersedes it, and for the export contract a versioned change, because files already handed out cannot be recalled.

## 8. Existing rulings touched

D-020 is read, not changed. Option A for Question 2 keeps D-020 exactly as it stands; Options B and C both end the placeholder, which D-020 says F-127 would do, so either would be recorded as D-020 being completed rather than amended. D-012's approval classes are applied, not changed: both questions are Owner-class because both change product scope or the shape of a user's data leaving the app. The inventory's classes for F-106, F-107, F-108 and F-127 would change if Question 2 or a Question 1 option narrows 1.0, and that change is recorded in the inventory in the same pull request that records the ruling.

## 9. Ruling (fill when answered)

Pending.
