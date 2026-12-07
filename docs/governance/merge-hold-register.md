# Merge hold register

The rule this register serves is [merge-hold.md](merge-hold.md). The check that reads it is
`ci/merge-hold-check.py`, run as `hold-approval` on every pull request.

One row approves one pull request at one head. The head is the full 40-character commit id, copied
from the pull request, never abbreviated and never inferred. A row stays after it stops applying: the
register records what was approved and when, and a later push simply means the row no longer names the
current head.

The register is append-only. A row may be superseded by a later row, never edited or removed.

**The register holds no entries.** Until an entry exists, the check refuses every pull request, and
that is the intended state at the moment the check lands rather than an oversight.

| Pull request | Head | Approved by | Approved at (UTC) | What was approved |
| --- | --- | --- | --- | --- |
