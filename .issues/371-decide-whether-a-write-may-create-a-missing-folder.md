# Decide whether a write may create a missing folder

Kind: decision.

## Context

A write cannot create folders, so the target's folder must already exist. I chose this so undo never has to remove folders. A new spreadsheet in a new subfolder needs the folder made first. Options: allow folder creation, recorded and removed on undo as moves do.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). Decided by product: allow a write to create its missing folder, recorded as a change and removed on undo when empty, as a kind in relay#387's one record. Kira wants the agent to make new spreadsheets in time, but a new file in an existing folder covers the first use.
