# Decide whether a public role may see its memo outcomes

## Context

Kind: decision. Came from phase P3.

Item as reported by the P3 session:

A public role never sees a memo's outcome. Options: add `memo/closed` to `public-item-events` so a public role's own outcomes could be shown. I did not, because the labels property test, which treats outcomes as relay content, fails if it is added.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P3 (2026-11-17)

Dropped: keeping outcomes out of a public role's view is the safe default, and changing what counts as public is Kira's to decide. Nothing in the plan needs it. Reopen when a public role needs its outcomes.
