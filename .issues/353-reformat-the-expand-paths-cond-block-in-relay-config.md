# Reformat the expand-paths cond-> block in relay.config

Kind: minor. Lens: architecture. File: src/relay/config.clj.

## Context

The expand-paths update has misaligned indentation (cond-> arms pushed far right), so it reads badly next to the surrounding code. Fix: Reformat the cond-> block in the normal style.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). Code tidiness with no effect Kira sees. relay#351 may disappear with relay#385's per-role house; check before doing it.
