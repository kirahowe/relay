# Give --compare a baseline that can merge several runs

## Context

Kind: deferred. Came from phase P3.

Item as reported by the P3 session:

The old-run side of `--compare` takes one run, so a before baseline has to include the new cases. I made the before run from a copy of the tree with recall removed (scratchpad/relay-before). A proper baseline mechanism, such as merging runs or pinning one, is not built.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P3 (2026-11-17)

Later, P3. The P3 after-run is now a full baseline that includes the recall cases, so the next phase end can compare against one run. Merging runs is a convenience.
