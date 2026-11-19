# Keep file writes and moves as one record of changes to Kira's files

## Context

Filed by triage's architect on 2026-11-19, from the inbox after P5a
(decision 14).

The abstraction at fault is how P5a added writes beside relay.moves. A
write is a second record (`:edits` in core state, relay.edit and
relay.edits) next to `:moves`. The two share the log's sequence numbers,
and `relay.edits/undo-outcome` picks one by checking the write record
first. Every surface built for moves (the CLI undo usage and help, the
"no such move" refusal, serve's docstring, the role's read tool, the
client's undo key) names moves, and each one had to be found and patched
for writes, or was not.

Symptoms:

- relay#357: `relay undo 99` says "There is no move 99", and the short
  `relay help` still says undo puts back "files that were moved".
- relay#352: serve's undo docstring still names `relay.moves/undo!`.
- relay#381: write numbers are log sequence numbers, so "write 2" comes
  with no write 1, and the role is told to point Kira at a number she
  has to look up in `relay edits`.

Related, not blocked: relay#361 (writes in `relay ready` and the client's
undo key; P5a's ready.clj already adds an edit item, so check what is
still missing), relay#362 (no `files_edits` tool beside `files_moves`).

## Options

1. One record of changes to Kira's files, with a kind (`:move` or
   `:write`). It gets one number sequence of its own, one `relay
   changes` list and one `relay undo <n>` path. relay ready has one item
   kind with the kind shown, and the role gets one read tool. The undo
   and refusal texts are written once and branch on kind and
   `:existed`. This removes the class. Cost: rework of core state and
   events for moves and writes (no backward compat yet, per Kira),
   relay.files, relay.edits, ready.clj, the CLI and the tools, and their
   tests.
2. Keep two records, but give every surface one dispatch:
   `undo-outcome`, one help and refusal text that names both, and one
   list command that merges the two by number. Less churn, but the next
   kind of file change (a new folder, relay#371) is a third record to
   wire into the same places.
3. Fix each text as filed (relay#357, #352, #381).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P2), option 1 (one record of changes with a kind). Kira sees confusing numbers and texts that say move for a write, but nothing is lost. No backward compat yet, so the merge is cheapest now, before the folder kind (relay#371) lands as a third record. Take relay#361 and #362 inside it.
