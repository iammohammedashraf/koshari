# Stale-head probe, 8 December 2026

A throwaway record for the stale-head case (case 3 of the issue 208 boundary verification):
a pull request approved at one head, then pushed to a second head, to observe whether the
approval stays attached and whether the merge box still reads Approved with all five required
checks green on the new head.

This branch is not intended to merge.

Second commit (H2) pushed after the approval on H1, to see whether the approval stays attached and the required checks rerun.
