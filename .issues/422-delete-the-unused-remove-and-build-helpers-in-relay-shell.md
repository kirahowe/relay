# Delete the unused remove! and build! helpers in relay.shell

## Context
Kind: minor. Lens: architecture. File: src/relay/shell.clj.

`remove!` has no caller in src or test; the CLI now uses `remove-all!`. `build!` is called only from tests, because the CLI uses `build-all!`. Both are single-house paths that nothing in production uses. Their docstrings say 'use remove-all!', which confirms they are leftovers. Fix: Delete `remove!`. Either drop `build!` and make the tests call `build-all!` with a one-element vector, or keep it and say it exists for tests.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed later (P3): dead code Kira never sees.
