# Let a reviewer see the changed file before the script pauses

Kind: stumble.

## Context

I could not run the script's 'press return' pause. I fed it empty input, so I never looked at the changed file myself. I can only report that the CLI printed success.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). A try_it script that pauses for input cannot be walked by an agent. Give it a non-interactive mode that prints the changed cells. Kira tries the slice herself, so it blocks nothing.
