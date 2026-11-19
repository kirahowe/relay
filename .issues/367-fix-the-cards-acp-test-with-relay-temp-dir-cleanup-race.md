# Fix the cards-acp-test with-relay temp-dir cleanup race

Kind: deferred.

## Context

Possible cleanup race in the cards-acp-test with-relay fixture (DirectoryNotEmptyException on temp-dir delete). It should be filed as an issue; I did not file it.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). A possible test cleanup race. It costs agents a rerun, not Kira anything. Mark the run id if it fails again.
