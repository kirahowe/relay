# Split the line model and press arming out of board.go

Kind: minor. Lens: architecture. Came from phase P2e. File: /Users/kira/code/projects/relay-tui.p2e/internal/core/board.go

## Report

board.go is 1752 lines and grew again with the LineAt/add-line logic. Not new damage, but the file keeps accumulating unrelated concerns (input editing, press arming, line model).

## Fix

File an issue to split the line model (LineAt, add/edit line kinds) and the input/press arming out of board.go. Not for this phase.

## Triage after P2e (2026-11-18, product)

Later (P3). Code shape only; Kira never sees it. Best done with relay#315, which rewrites the arming half of the same code: move arming out of board.go then, and the line model after.
