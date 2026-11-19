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

## Seen again
- 2026-11-20 (from phase P5b, kind: decision): One :house :memory and :cpus value applies to every house, so each shell gets the same amount, with the README advising 2G. Alternative: a per-house override such as `:edit-memory`, if the steward's house should be smaller than Books' noj REPL.
