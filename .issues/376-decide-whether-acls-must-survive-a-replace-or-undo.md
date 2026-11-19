# Decide whether ACLs must survive a replace or undo

Kind: decision.

## Context

ACLs are not preserved across a replace or undo; only bytes, permissions and extended attributes are. Say if ACLs matter.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Now (P1). Same no-data-loss guarantee as relay#358, at lower reach. Whether ACLs must be kept is Kira's question (asked in docs/plans/log/2026-11-19-triage-P5a A role that works on your files (decision 14).md). Until she answers, the fix is the cheap half: undo and a write name it when the original had an ACL they did not restore, in the same report as relay#358.

## Kira, 2026-11-19

Tell her: keep bytes, permissions and extended attributes exact, and report when an ACL could not be restored. Full ACL restore can come later.

## Seen again
- 2026-11-20 (from phase P5b, kind: decision): ACL handling is report-only, as Kira decided on relay#376. A write or undo of a file that had an ACL says so but does not restore it. Full restore on macOS would need a chmod +a round trip, which is a later decision.
