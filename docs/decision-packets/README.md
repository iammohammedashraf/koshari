# Decision packets

Where Instinct prepares evidence for the Director and the Owner before a decision is made. One folder per request. One conversation with the Director; the packet ID is the handle.

## How the Owner uses it

Send the Director one line: "Instinct needs a decision. Review DR-###."

## How the Director finds a packet

1. Open `docs/decision-packets/INDEX.md`. Active requests are at the top.
2. Open `docs/decision-packets/DR-###/packet.md`. It states the exact decision requested and links every piece of evidence.
3. Evidence lives in `docs/decision-packets/DR-###/evidence/` or links to PRs, issues, commits and review comments.
4. Rulings are final only when they appear in `decisions.md` as a `D-###` entry. The packet and the entry reference each other.

## Source-of-truth rules

- `decisions.md` stays the append-only log of FINAL rulings. Packets are requests plus evidence. Do not copy rulings into packets as a second record; link the D-### entry.
- DR IDs are never reused or renumbered. A withdrawn packet keeps its ID with status `withdrawn`.
- Existing Owner decisions and financial policy are never changed by a packet. A change is a new request and, if approved, a new D-### that supersedes the old one by name.
- Issue #3 (Control Room) carries the one-line "Instinct needs a decision: DR-###" notice. Issue #33 is the origin of this workflow.

## Lifecycle

`draft` -> `open` (sent to Director) -> `answered` (ruling recorded in decisions.md) -> `archived` (INDEX moves it to Archived; the folder stays in place).
Other end states: `withdrawn`, `superseded` (name the DR or D that replaces it).

Instinct creates packets, keeps INDEX.md current in the same PR that changes a packet, and records the ruling in decisions.md with the authorizing role and message ID. Instinct does not approve its own packets.

## Approval classes

- Owner: product direction, scope expansion, security-risk acceptance, publication, licensing, exceptional permissions, paid services, real user data, destructive actions, financial policy.
- Director: approval within established boundaries (per decisions.md D-012).
- Instinct: routine research, documentation, approved testing and already-authorized execution. No packet needed.

## What must never go in a packet

Credentials, signing keys, personal financial data, real user data. Redact before committing. Screenshots must come from test data only.

## Evidence conventions

- Text first: reports, test output and verdicts as `.md` or `.txt` (copied verbatim, with the source URL on top).
- Images as `.png` (small; use test data). PDFs allowed when they are the original review report.
- Name files `NN-short-name.ext` so order is clear.
- Link PRs, commits and comments by full URL. For code, link a commit SHA, not a branch.
- Big files: if evidence outgrows the repo, stop and ask the Owner about extra storage. Do not connect any service.

## Director access: verified results and limits

Verified 2026-12-04 by the Director through the ChatGPT GitHub connector only (DR-001 access check):

| Capability | Result |
| --- | --- |
| Repo files (INDEX, README, packets, evidence, decisions.md) | Works |
| Issues #3 and #33, and issue comments | Works |
| PR metadata, diffs, commit list, labels | Works |
| PR discussion comments | Works |
| PR review submissions and inline review threads | Not returned by the connector |
| Milestones | Not verified through the connector route |
| Images (PNG) | Probe committed (DR-001/evidence/03-access-probe.png). Director read-back 2026-12-04: readable - the three colour bands and the marker text ACCESS PROBE PNG-7Q2 came through |
| PDFs | Probe committed (DR-001/evidence/04-access-probe.pdf). Director read-back 2026-12-04: NOT verified - the connector returned the PDF only as base64 and could not render or extract it, so neither the text ACCESS PROBE PDF-3K9 nor the red triangle was confirmed |

Probe result (2026-12-04, Director's read-back through the connector, issue 3 comment 7411894451): image readable - the PNG's three colour bands and the marker text ACCESS PROBE PNG-7Q2 came through. PDF not verified - his connector retrieved it only as base64 and could not render or extract the content, so PDF inspection is recorded as not verified, not as passed. The text fallback above applies to PDFs until a rendering route is confirmed.

### Fallbacks (no Owner relaying needed)

- Review verdicts: Instinct copies each verdict verbatim into the packet as text (reviewer, exact head SHA, verdict, findings), because review submissions and inline threads may not be visible. Post the verdict as a plain PR comment as well, since discussion comments are readable. Keep the review-comment URL as a pointer only; it is for human audit and may not open for the Director.
- Milestones: do not rely on them. Phase and step live in packet.md ("Related") and in issue titles and labels. Add a milestone only as a convenience copy.
- Images: if the probe is unreadable, the packet describes each screenshot in text (what it shows, what to check) and the image stays as audit evidence. PDF reports are mirrored as Markdown.
- Extra storage is not assumed. If these fallbacks are not enough, that is an Owner decision.

## Labels

`decision-request`, `decision-answered`, `owner-approval`, `director-approval`. Optional on any issue or PR that relates to a packet.

