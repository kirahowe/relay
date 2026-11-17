# Decide whether operator-side recall should search a role

## Context

Kind: minor (lens: architecture). Came from phase P3.

File: /Users/kira/code/projects/relay.p3/src/relay/tools.clj

Item as reported by the P3 session:

The recall tool takes the role from `own`, which for the operator reads :owner. The recall schema has no owner parameter, so an operator call searches role nil. The journal tool has the same pattern, so this is consistent, not new. Fix: None needed unless operator-side recall is wanted.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P3 (2026-11-17)

Dropped: Kira reaches recall through the steward, and the journal tool has the same shape. Nothing in the plan asks for operator-side recall.
