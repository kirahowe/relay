# Fix the stray bracket and binding layout in edit's reads-outside-problem

## Context
Kind: minor. Lens: architecture. File: src/relay/edit.clj.

In `reads-outside-problem`, deleting the `untrusted` binding left a lone `]` on its own line, closing the `let` bindings. It reads like an editing accident. Fix: Close the binding vector on the `source-problem` line.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed later (P3): layout tidiness Kira never sees. Small enough to take with #424 or the next change in relay.edit.
