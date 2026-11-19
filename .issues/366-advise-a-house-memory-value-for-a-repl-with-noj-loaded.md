# Advise a house :memory value for a REPL with noj loaded

Kind: deferred.

## Context

Whether the `relay.edn` `:house` `:memory` default (the runner's own default is 1G) is enough for a REPL with noj loaded. The live test sets 2G. The README does not yet advise a value.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). Becomes a per-house value under relay#385 option 1; advise it in the README there.
