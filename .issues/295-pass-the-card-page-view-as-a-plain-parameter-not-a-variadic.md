# Pass the card page view as a plain parameter, not a variadic

## Context

Kind: minor. Lens: architecture. Came from phase P2d.
File: /Users/kira/code/projects/relay-tui.p2d/internal/render/board.go

cardLinesFor, cardPanel and cardFrame gained a trailing variadic `pv ...pageView` that is read as pv[0]. This misuses variadics as an optional argument, which is unlike the surrounding code, and lets a caller pass several values that are then silently ignored. Fix: Take a plain `pageView` parameter and pass the zero value from the callers that have no page, or put the view on a small options struct.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2d (2026-11-18, product)

Later, P3. A code-shape cleanup Kira never sees.
