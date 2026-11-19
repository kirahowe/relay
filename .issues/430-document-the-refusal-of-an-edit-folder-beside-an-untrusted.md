# Document the refusal of an edit folder beside an untrusted mount

## Context
Kind: deferred.

The README, spec/relay.allium and issue 385 details were not updated to say that a trusted :house mount holding an untrusted one now refuses :edit. The error message says it; the docs may want a line.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed now: the architect names a guarantee (relay AGENTS.md: update README.md, resources/AGENTS.md and spec/relay.allium when behaviour changes). Load now refuses an untrusted :house mount that holds, sits inside, or is an :edit folder, and only the error says so. A line in the README and the spec; it can ride with landing P5b.
