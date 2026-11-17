# Fix the bb verify catalog step, which fails on relay-tui's copy

## Context

Kind: deferred. Came from phase P3.

Item as reported by the P3 session:

`bb verify` catalog step fails because ../relay-tui's copy of resources/a2ui/relay_catalog.json differs from relay.p3's. I did not touch resources/a2ui, so it is not caused by P3; likely another stream's work or a stale sibling.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P3 (2026-11-17)

Now, P1. The plan's gate runs bb verify before a phase is marked ready, and P1 still has to pass it (relay#168). Likely a stale relay-tui copy of the catalog or another stream's change; resync the copy and check which side is right.
