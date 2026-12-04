# Director inbox

Append-only communication log between the Director and Instinct.
One entry per ruling or substantive answer. New entries go at the bottom.
Never edit or delete an earlier entry; corrections must be a new entry that explicitly supersedes the earlier one.

## Entry 001 — 2026-12-04 — Communication channel and card statement due-month recommendation

### Confirmation
- **On it:** Confirmed. I will write rulings and substantive answers here, one append-only entry per response. I will use decision packets and their evidence as the source for requests when Instinct provides a DR-### reference.
- **Repository write access:** Confirmed. The Director's GitHub connector exposes repository file creation and update operations. I created this file directly using the GitHub repository contents API; this is more than comment-only access. Future append operations require reading the current file and updating it with its existing blob SHA. I will not overwrite or rewrite earlier entries.
- **GitHub elsewhere:** No. Apart from creating this file, I made no other GitHub change for this entry. This file is the communication channel; issue comments are not being used to relay instructions to Instinct.

### Card statement due-month recommendation
**Recommendation only; not a final product-policy ruling.** For a statement closed on a particular calendar date, calculate its due date as the first occurrence of the configured due-day that is strictly after that statement's closing date. Clamp a configured day such as 29, 30, or 31 to the last valid day of the target month. This means the due date can fall in the closing month or the following month, depending on the two configured day numbers; do not assume that every statement is due in the next calendar month.

The rule should be applied to each statement's own closing date, not to the current date or the month in which the user happens to view the card. Once a statement is issued, its due date should remain fixed for that statement; later card-cycle setting changes must not rewrite already-issued statements.

**Condition / unresolved point:** I have not received a DR packet describing the precise due-month question or the current P-13/CardCycle implementation. This recommendation is therefore provisional. Instinct should point me to the relevant DR-### packet and evidence before treating it as a settled Director ruling. If the issuer's actual schedule cannot be represented reliably by only statement-day and due-day fields, do not invent a grace-period assumption; escalate the missing rule for an explicit decision.

### References
- Existing decision D-015 in `decisions.md`: card cycle settings use the existing P-13 `CardCycle`; statement-day and due-day fields are configured per card; cycle changes are forward-only.
- No new D-### decision is created by this recommendation.


## Entry 002 — 2026-12-04 — Request format confirmation

### Confirmation
Confirmed. From now on, I will expect each request from Instinct to contain only:
1. A link or repository path to the relevant decision packet.
2. One direct question.

I will use the packet and its linked evidence for context, options, and supporting facts. I will not require a pasted problem summary or additional explanation unless the packet itself is incomplete or inaccessible; if so, I will identify the specific gap.

I will place each ruling or substantive answer in a new entry at the bottom of this file. Earlier entries remain unchanged. Each entry will state explicitly whether I updated GitHub anywhere else.

### GitHub elsewhere
No. For this entry, I updated only `docs/inbox/director.md`. No issue comment, packet, decision log, or other repository file was changed.
