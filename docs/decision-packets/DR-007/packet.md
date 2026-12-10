# DR-007 Export formats, the CSV column contract, and customisable navigation in 1.0

- Status: answered
- Opened: 2026-12-10
- Requested by: Instinct
- Approval class: Owner
- Authority required: Owner: product direction and scope, per the approval classes in `docs/decision-packets/README.md` and D-012. Question 1 turns on an approval the Owner has already given and that the repository has not carried out, and question 2 changes what 1.0 contains; neither is Instinct's to settle.
- Related: F-106, F-107, F-108 (export formats), F-127 (customisable bottom navigation); Director Entry 017 item 5; D-020; D-012; PR 259 (F-042, merged 2026-12-10)
- Ruling: D-075 in `decisions.md` (the Owner's ruling of 10 December 2026, Telegram message 92070042, relayed by Main)

## 1. Decision requested

Two decisions.

**Question 1.** The Owner approved on 4 December 2026, in the Director's Entry 017 item 5, moving "Excel/PDF/CSV export formats out of the initial release and into a later release", and asked for a scope and roadmap change that maps them to feature IDs. Nothing has carried that out: no decision entry records it, and `docs/01-feature-inventory.md` still marks F-106 (Excel), F-107 (PDF statement) and F-108 (CSV) as IN for 1.0. So the question is whether that approval is carried out now, with the inventory rows moved to LATER and the work scheduled after 1.0, or whether it is reversed and all three ship in 1.0. Whichever way that goes, the CSV column contract has to be settled before the CSV can be built, and it is set out here so it can be decided in the same ruling rather than discovered by whoever writes the first export.

**Question 2.** Whether customisable bottom navigation (F-127) is built in 1.0, replaced by a fixed complete navigation bar, or left unbuilt with D-020's two-item placeholder standing. The inventory lists F-127 as IN; D-020 keeps the placeholder until F-127 and forbids any broader customisation ahead of it. Those two are compatible only if F-127 is built during 1.0, and a ruling should say whether it is.

## 2. Context and why now

**Exports.** The only export in the app today is the backup: `KoshariBackup.export` writes the JSON container, and there is no CSV, XLSX or PDF writer in the tree. `docs/03-architecture.md` records the intended approach (a small in-house XLSX/CSV writer, no Excel library; the Android platform PDF API), so the technology is settled and the content is not.

The harder problem is what a row is. The ledger does not store one row per transaction: it stores events, and an event carries legs. A transfer is one event with two account legs, one per account (Posting.kt). A split expense is one event with several account legs and several category legs (Splits.kt). An edit is a reversal event plus a new event, and a reversal names the event it reverses. So a CSV written one row per event cannot carry "the account, the category and the amount", because an event may have several of each; a CSV written one row per leg can carry them, but then one user action spans several rows: a transfer's two legs are -100 and +100, so a reader who sums the amount column sees them net to zero rather than read as one movement of money, and a reader who does not pair the legs by group cannot tell which rows belong to one action. Either choice is defensible; neither can be discovered later without breaking files users already have.

**Navigation.** F-127 is in the inventory as IN, and D-020 keeps a temporary two-item Accounts / Statements bar until F-127 is built, while saying the full customisable system is not built now and must not be pre-empted. Every screen added since has been reached from settings or from an existing screen, which works but does not scale: the app has more top-level surfaces than two. Building customisable navigation means a navigation model (which destinations exist, their order, which are hidden), its persistence, a settings surface to edit it, and its interaction with the Home dashboard customisation in F-126, which is a second customisable surface. That is a feature, not a screen.

Nothing else is blocked by either question: the ledger, budgets, backup, circles and cards work does not depend on the export contract or on the navigation model. What is blocked is any export work and any further screen that needs a top-level home.

## 3. Options and consequences

### Question 1: the deferral, and the CSV contract

**Option A: carry out the approved deferral, and settle the contract now.**
F-106, F-107 and F-108 move to LATER in the inventory, no export ships in 1.0, and the column contract below is recorded now so that the later work is a build rather than a design.
- Consequence: the repository finally matches the Owner's approval of 4 December 2026, and 1.0 gets smaller by three features at no cost to the ledger.
- Cost: the contract is fixed without the feedback of real use, and it has to be good enough to live with.
- Risk: a contract written a release early may need a version bump before it ships, which is cheaper than changing it after users have it.

**Option B: carry out the deferral and defer the contract too.**
The inventory rows move to LATER and the contract is decided when the exports are built.
- Consequence: nothing is decided before it is needed.
- Cost and risk: the first implementation will decide the contract by accident, and the questions below (row unit, reversal link, amount units) will be answered by whoever writes the code under delivery pressure.

**Option C: reverse the deferral and ship all three in 1.0.**
Excel, PDF and CSV all ship, using the contract below.
- Consequence: the app exports in its first release, which is what the inventory says today.
- Cost: three writers, three sets of tests and a PDF layout in the 1.0 stretch, and it contradicts Entry 017 item 5 unless the Owner says so explicitly.
- Risk: the largest of the four options for 1.0's schedule, and it delays whatever is behind it.

**Option D: ship the PDF statement in 1.0, defer the machine-readable files.**
The statement is the file most users want; CSV and XLSX wait.
- Consequence: a partial deferral that still contradicts Entry 017's wording, which defers all three.
- Cost: the PDF still needs a row model and a month layout, so it is not free, and the contract question returns with CSV.

**The contract, if any export ships or is specified (Options A, C or D).** One row per leg, not per event, because legs are what carry an account, a category and an amount. Columns, fixed order, English headers:
`event_id`, `leg_id`, `group_id`, `effective_date`, `created_at`, `kind`, `source`, `account_id`, `account`, `category_id`, `category`, `amount_minor`, `currency`, `note`, `reverses_event_id`.
- `event_id` is the row's own event, so `reverses_event_id` can be matched to the row it refers to. `leg_id` identifies the row within its event.
- `group_id` ties the legs and events of one user action together, which is how a reader finds the two halves of a transfer or the parts of a split. It is a join key, not the unit of a line: a reversal copies its original's `group_id` (`Ledger.kt`), so collapsing rows by `group_id` alone would merge an entry with the reversal that undid it, netting the amounts to zero and losing the reversal's own date. A collapsed line is formed per `event_id`, and a row that carries a `reverses_event_id` is kept as its own line, or paired with the row it names, so each action keeps its own date.
- `effective_date` is the stored effective date, a calendar date with no zone: the day the money moved as the user recorded it. `created_at` is the stored instant, written in ISO-8601 UTC with a `Z`. The ledger stores no event-time zone, so no local time of day is claimed for an event and the export does not invent one; a reader who wants a local time can render the instant in their own zone.
- `account_id` and `category_id` are the stable identifiers, written beside the names because names are not unique: two accounts can both be called `Visa`, and their rows would be indistinguishable by name alone. `account` and `category` are the names as the app draws them, which is what a person reads; `category_id` and `category` are empty on a leg that carries no category, as a transfer's account legs do.
- `amount_minor` is the signed amount in whole piastres, with `currency` separate. Whether it should instead be a decimal major-unit string is part of this decision; the ledger stores piastres, and an integer column is the only representation that cannot lose a piastre in a spreadsheet.
- Note as written, UTF-8 with a byte-order mark so Excel opens Arabic notes correctly.
- A reversal row carries the negated amount and its `reverses_event_id`; nothing is ever deleted or rewritten, so a reader who ignores reversals will see an edited entry twice.

### Question 2: navigation

**Option A: F-127 stays unbuilt in 1.0.**
D-020's placeholder stands, new surfaces keep being reached from settings, and F-127 is reconsidered after 1.0.
- Consequence: no navigation model to design, build or test in this stretch, and no risk of a second navigation mechanism.
- Cost: the top-level surfaces keep growing behind settings, and F-127 changes from IN to LATER, which is a scope change that must be recorded as one.

**Option B: build customisable navigation in 1.0.**
Destinations, order and visibility, a settings surface to edit them, and the persistence that goes with it.
- Consequence: the app gets a home that matches its size, and D-020's placeholder is replaced exactly as D-020 contemplates, so this completes D-020 rather than changing it.
- Cost: the largest of the three. It needs its own design and tests, and a decision about how it interacts with F-126's dashboard customisation; two customisable surfaces that disagree are worse than one fixed one.
- Risk: it delays the exports and everything queued behind them, and a navigation model designed before the screens it must hold are final is likely to be rebuilt.

**Option C: a fixed complete navigation bar in 1.0, customisation later.**
Every top-level destination is reachable from a fixed bar in a fixed order; nothing is user-configurable.
- Consequence: reachability is solved now for a fraction of the work, and the customisation model can be designed later with the real screen set in front of it.
- Cost: it ends D-020's placeholder before F-127 exists, so it does not complete D-020; it supersedes it, and would be recorded as a new entry naming D-020 as superseded.
- Cost: it also means touching every screen's entry point once now and once again when customisation arrives.

## 4. Instinct's recommendation

This is a read, not a decision, and it is the Owner's or the Director's to overrule.

On Question 1, Option A. The Owner has already approved the deferral and the repository has not carried it out, so the first thing a ruling should do is end that contradiction one way or the other; carrying it out is the reading that matches his recorded words. Settling the contract now costs one decision and saves the later build from deciding it by accident. Option C is the only one that keeps all three in 1.0, and it should be chosen only if the Owner wants them badly enough to spend the stretch on them.

On Question 2, Option C. A fixed complete bar removes the real problem, that surfaces are buried behind settings, without committing to a customisation model designed before the final screen set exists. It costs a D-020 supersession, which is honest and visible. If the Owner would rather keep 1.0 as small as possible, Option A is defensible as long as the inventory records F-127 as moved to LATER rather than left saying IN.

## 5. Independent reviewer findings

This packet has been reviewed on each head the pull request has carried. Each verdict is copied here with the head it names, because review submissions and inline threads may not be visible where the ruling is read.

- Verdict 7578961780, APPROVE, on head `cdbf5262597e67cbf27534212a63d0c740829dd6`, taken through Google AI Studio on the config-h profile with the pack written for this pull request and the diff from its merge base, and recorded with the scope block `ci/gemini-verdict-check.py --print-scope --pr 261` printed for that head. It reviewed the packet before the corrections listed below, and it raised nothing.
- Verdict 7580908609, APPROVE, on head `7b640495a7419124733a3998e5e5502a70c01533`, the same route and the same scope method, after the corrections to the row unit, the event id column, the account and category identifiers, the time definition, the reversal collapsing rule, the D-020 wording and this section.
- Verdict 7595787264, APPROVE, on head `b12d71d47e090bea840dbbdf8dc4b8f43de8933f`, after the ruling was recorded in section 9 and in D-075, and before the Owner's correction of its reading had reached the packet.
- Verdict 7595895044, APPROVE, on head `18dfa1d73026c621ce6b50fa00e53caab96ad4f3`, after the correction was recorded in section 9, in D-075 and in the inventory.
- The verdict on the head that merges is the one posted on the pull request for that head. It is taken after this change and is not copied here, because the head it names cannot be written into the file it reviews.

The findings raised on this pull request, from the review partner and from these reviews, are dispositioned in their own threads on the pull request rather than copied here: the export deferral recorded in Director Entry 017 item 5, the row unit, the event id column, the account and category identifiers, the time definition, the reversal collapsing rule, the D-020 wording, the review record in this section, `INDEX.md`'s next id, the ruling's one-record question and the verdicts copied above.

## 6. Evidence

- The Owner's approval being asked about, Entry 017 item 5: https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/docs/inbox/director.md
- Inventory rows still saying IN: F-106, F-107, F-108 in section 1.6, F-127 in section 1.7: https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/docs/01-feature-inventory.md
- Build state for all four rows: https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/docs/feature-map.md
- Architecture, the intended writers: https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/docs/03-architecture.md
- The only export in the tree, the JSON backup: `KoshariBackup.export` in https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/data/src/main/kotlin/com/instinctappsv8/koshari/data/Backup.kt
- Why the row unit is the leg: `LedgerEvent.legs`, `EventKind`, `EventSource` and the reversal rule in https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Model.kt; a transfer's two legs in https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Posting.kt; a split's account and category legs in https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Splits.kt
- D-020, the navigation placeholder and its conditions: https://github.com/iammohammedashraf/koshari/blob/fe211d188c744838242b2fa8f723fe80995266d8/decisions.md
- D-012, approval classes: same file.

## 7. Risks, assumptions, unknowns

- A shipped CSV column contract becomes an interface. Users build sheets on it, so changing a column name, an order or a meaning later is a break. This is the main argument for deciding it deliberately.
- The assumption behind a per-leg contract is that a reader can use `group_id` to collapse a transfer or a split into one line when they want to. If that is wrong, the alternative is a second, per-action file, which is a fourth format and not in the inventory.
- Amounts: `amount_minor` as an integer is the only lossless choice, but a decimal major-unit string is friendlier in an Arabic-locale Excel. This packet does not settle it.
- The deferral in Entry 017 has never been recorded in `decisions.md`, only in the Director's inbox entry. Whatever is ruled here should be recorded as a decision entry, because a reader of the log alone currently sees nothing about it.
- Navigation: a fixed complete bar assumes the top-level set is stable enough to fix. If several more top-level surfaces are still coming, Option C would be revised once.
- Rollback: neither decision merges anything. A later correction is a new entry that supersedes this one, and for the export contract a versioned change, because files already handed out cannot be recalled.

## 8. Existing rulings touched

D-020 is the one this bears on. Option A for Question 2 leaves it standing; Option B completes it, since D-020 contemplates F-127 replacing the placeholder; Option C supersedes it, because it ends the placeholder before F-127 exists, and would be recorded as a new entry naming D-020 as superseded. D-012's approval classes are applied, not changed. Entry 017 item 5 is a Director entry carrying an Owner approval, not a `D-###`; if the deferral is carried out, that is recorded as a decision entry so the log alone shows it, and if it is reversed, the entry names Entry 017 and says so. The inventory's classes for F-106, F-107, F-108 and F-127 change under most options, and that change is recorded in the inventory in the same pull request that records the ruling.

## 9. Ruling (fill when answered)

Answered 10 December 2026 by the Owner, in his private Telegram chat with Instinct, in two messages relayed by Main the same evening: message 92070042 at 20:04 EET, "1B and 2A", and message 92107054 at 20:12 EET, which corrects the reading of the first. Recorded in `decisions.md` as D-075, which is the source of truth for what was decided and is not copied here.

His answer to both questions, in one message: "1B and 2A".

**Question 1: Option B.** The deferral the Owner approved on 4 December 2026 is carried out: F-106 (Excel), F-107 (PDF statement) and F-108 (CSV) move to LATER in `docs/01-feature-inventory.md`, so no export ships in 1.0, and LATER keeps its defined meaning, deferred, not in 1.0, not lost. Option B approves no contract. The CSV column contract is not settled now, and it is not delegated to whoever builds the first export: before any export implementation starts, Instinct drafts the proposed CSV contract and puts it to the Director as its own ruling, and any decision that affects financial meaning or accounting policy goes to the Owner. Section 3's contract above is therefore an option that was not adopted: it fixes no row unit, column, column order, identifier, date format, amount representation or encoding, it binds nothing, and it must not be cited later as the agreed contract or treated as a design already approved.

**The correction, and what it changes here.** Section 3's Option B says the contract is decided when the exports are built, and that the first implementation will decide it by accident. That is not what the Owner's answer does, and he said so at 20:12 EET in the message cited above: "I don't approve that interpretation. Deferring the contract means no contract has been approved, not that the first implementer receives authority to decide it without review. Before export implementation starts, Instinct should bring the proposed CSV contract to the Director for a separate ruling. Any decision affecting financial meaning or accounting policy must come to the Owner." The ruling is recorded with those terms, and this packet's own account of Option B is corrected by them rather than left standing beside them.

**Question 2: Option A.** F-127 stays unbuilt in 1.0. It moves from IN to LATER in the inventory, and that move is recorded as a scope change in the inventory's amendment table and in D-075. D-020's two-item Accounts / Statements bar stands unchanged as the placeholder: no navigation model, no fixed complete bar in its place and no navigation settings surface is built in this stretch, and D-020 is neither completed nor superseded by this ruling.

The inventory rows changed in the same change that records this ruling, with the change recorded in section 1.9 so the notes on those rows stay as they were written. The export-deferral finding this packet answered on the pull request was held open only until this ruling arrived, and it is closed with the ruling on the record.
