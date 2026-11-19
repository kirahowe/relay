# Confirm the tick skips a house with no role holding shell

## Context
Kind: decision.

The tick no longer starts a shared container when :house exists but no role holds :shell. Before, it did. I judged that harmless and cheaper; say if you want the old behaviour.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Dropped, decided by product: keep the new behaviour. A container no role can use costs memory on the Mac and does nothing for Kira; a house starts when a role that holds :shell needs it. Not a label or hold change, so it is not hers to decide.
