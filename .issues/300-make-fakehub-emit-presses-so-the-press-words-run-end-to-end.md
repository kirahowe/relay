# Make fakehub emit presses so the press words run end to end

## Context

Kind: deferred. Came from phase P2d.

fakehub does not emit `presses`, so the press words are tested at the render, wire and model levels but not through the fake hub end to end. The real-relay e2e test (`-relay /Users/kira/code/projects/relay.p2d`) passes. A real press-to-done run needs a model wake, and I did not run one by hand.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2d (2026-11-18, product)

Later, P3. The press words are tested at render, wire and model level, and the real-relay e2e test passes. Do it with relay#145.
