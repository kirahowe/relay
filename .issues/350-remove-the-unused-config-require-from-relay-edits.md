# Remove the unused config require from relay.edits

Kind: minor. Lens: architecture. File: src/relay/edits.clj.

## Context

The require `[relay.config :as config]` is unused; the file only has a local named `config`. Fix: Remove the require.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). Code tidiness with no effect Kira sees. relay#351 may disappear with relay#385's per-role house; check before doing it.
