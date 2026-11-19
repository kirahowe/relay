# Show file writes in relay ready and the undo key

Kind: deferred.

## Context

`relay ready` and the client's undo key do not show file writes. Only moves are items there; writes are undone with `relay undo <n>` or `_relay/undo`. relay-tui is out of scope.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P2), inside relay#387. Kira should see what changed in her files where she already looks. Check what P5a's ready.clj already shows before building.
