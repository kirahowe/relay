# Decide whether a runaway REPL evaluation needs a restart command

Kind: decision.

## Context

A runaway evaluation inside the persistent REPL is stopped by ClojureMCP's own timeout, not killed. `relay house down` or the next container start gives a fresh REPL. I chose not to add a host-side REPL restart. Say if you want an explicit restart command.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). Decided by product: no restart command yet. relay house down gives a fresh REPL, and under relay#385 option 1 that takes one role, not every shell role. Revisit if a runaway evaluation shows up in use.
