# Make scratch-labels public or keep one name

Kind: minor. Lens: architecture. File: src/relay/shell.clj.

## Context

`scratch-labels-now` is a one-line public wrapper over the private `scratch-labels`, which adds an API with no behaviour. Fix: Make `scratch-labels` public and call it from relay.edits, or keep one name.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). Code tidiness with no effect Kira sees. relay#351 may disappear with relay#385's per-role house; check before doing it.
