# Move recall out of core.clj into its own namespace

## Context

Kind: minor (lens: architecture). Came from phase P3.

File: /Users/kira/code/projects/relay.p3/src/relay/core.clj

Item as reported by the P3 session:

recall adds about 110 lines to an already 4758-line core.clj. This matches the file's existing pattern, so it is not damage, but it is a natural seam for a relay.recall namespace. Fix: Consider extracting recall-items, recall and prompt-recall to their own namespace in a later cleanup. Not needed for P3.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P3 (2026-11-17)

Later, P3. Fold it into relay#198 option 1 if that runs first; on its own it is a tidy-up.
