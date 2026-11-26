# Find why TestOutsideTextIsDrawnAsItWasSent failed on one relay-tui seed

## Context

Seen by the relay-tui agent on relay#474: TestOutsideTextIsDrawnAsItWasSent failed once on a random seed and passed on three reruns. The input `http:ev**il.**example/steal?d=1` was drawn defanged as `hxxp:ev**il[.]**…`. Unrelated to /setup, but may be a real defang edge case with markdown emphasis inside a host.

## Acceptance criteria

- [ ] 

## Plan

## Log
