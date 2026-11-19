# Make the letter-case scratch test run on a case-sensitive disk

## Context
Kind: deferred.

The letter-case test runs only when the temp disk is case-insensitive (it is skipped otherwise). On a case-sensitive disk only the symlink case is exercised.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed later (P3): Kira's Mac disk is case-insensitive, which is where the test runs; the case-sensitive path is covered for symlinks. Costs nothing until relay runs elsewhere (a non-goal here).
