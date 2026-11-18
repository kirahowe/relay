# Keep the display name out of core.Press

## Context

Kind: minor. Lens: architecture. Came from phase P2d.
File: /Users/kira/code/projects/relay-tui.p2d/internal/core/board.go

core.Press now carries a `Name` field that the comment says the wire never sets. It is filled by render's withPressNames, which copies every page and press on each draw. A presentation-only value now sits in the core data type, and pressName falls back to roleName(Role{Title: p.To}), which duplicates the logic in `named`. Fix: Keep the display name out of core.Press. Pass a name-lookup func or a map into pressNote and pressLines, and keep the fallback in one place.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2d (2026-11-18, product)

Later, P3. A presentation value in relay-tui's client core. Kira never sees it, and the press words are right on screen.
