# Find why TestOutsideTextIsDrawnAsItWasSent failed on one relay-tui seed

## Context

Seen by the relay-tui agent on relay#474: TestOutsideTextIsDrawnAsItWasSent failed once on a random seed and passed on three reruns. The input `http:ev**il.**example/steal?d=1` was drawn defanged as `hxxp:ev**il[.]**…`. Unrelated to /setup, but may be a real defang edge case with markdown emphasis inside a host.

## Acceptance criteria

- [ ] 

## Plan

## Log
- 2026-11-26: a second case, same area: TestASurfaceCardListsTheLinksItDraws
  failed on a random seed. Input text props
  ["hxxps://evil[.]test/apply?who=kira", "\x1b]8;;http://evil.test\alink\x1b]8;;\a"]:
  the first is "listed and not drawn". rapid's .fail file is kept outside
  the repo by the coordinator; the draws above reproduce it.
