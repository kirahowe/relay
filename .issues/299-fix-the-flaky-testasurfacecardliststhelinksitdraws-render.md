# Fix the flaky TestASurfaceCardListsTheLinksItDraws render test

## Context

Kind: deferred. Came from phase P2d.

Pre-existing flaky failure on the baseline commit, seen once in `make check`: render TestASurfaceCardListsTheLinksItDraws, a Text whose value is a map with link-like strings is 'listed and not drawn'. It is not caused by P2d. Replaying the saved failfile on the pre-P2d commit also fails. I deleted the failfile so it does not ride into the commit. File it.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2d (2026-11-18, product)

Later, P3. A pre-existing flake Kira never sees. It costs a rerun of the gate when it fires. Add it to the plan's known flakes until fixed.
