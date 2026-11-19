# Record a write that landed before a later step failed as written, so undo works

## Context

## Acceptance criteria

- [ ] 

## Plan

## Log
From the adversarial review of P5a, minor:

edits.clj:80-88 with edit.clj:442. An exception after the rename or link put the file in place (the tmp delete failing in create-file!), or a post-write fingerprint mismatch (a sync client touching the file), records :failed and tells the role "Nothing was written", but the file was changed, and relay undo then refuses with "did not happen" (edit.clj:253). The original is still in edits/N/original. relay misreports what it did; not destructive.

## Triage after P2i (2026-11-19, product)

Placed now: a guarantee (decision 14, no data loss through relay undo). Recording :written when the file did change makes undo work; Kira's finance workbook is the first user.
