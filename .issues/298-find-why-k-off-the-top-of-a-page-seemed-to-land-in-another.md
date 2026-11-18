# Find why k off the top of a page seemed to land in another box

## Context

Kind: deferred. Came from phase P2d.

I could not reproduce the walk's 'k off the top lands in another box'. j, k, the arrows, g, G, Home, End, h and l never change the box or the inside flag in any box, so there was no code to change; the property now pins it. The likely cause is Esc followed quickly by k arriving as alt+k (relay#266, handled by EscThenKey), or the Chat box with the keys outside it, where k moves up by design. Worth a second look in the next walk.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2d (2026-11-18, product)

Later, P2. The walk felt it (E7), but it does not reproduce and a property now pins that j/k never change the box. Look again in the next experience walk; if it recurs, check relay#266's Esc-then-k path first.
