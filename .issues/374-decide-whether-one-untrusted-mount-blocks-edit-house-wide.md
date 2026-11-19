# Decide whether one untrusted mount blocks :edit house-wide

Kind: decision.

## Context

Mounts are house-wide, so one untrusted mount (for example Downloads) blocks :edit for every role. I kept the conservative rule and made the refusal message say so. Per-role mounts or a per-role shell would let a finance role coexist with an untrusted Downloads mount. Which does Kira want?

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Seen again
- 2026-11-20 (from phase P5b, kind: decision): An untrusted :house mount that is, holds or sits inside an :edit folder is now refused at load. Example: untrusted ~/Documents plus :edit on ~/Documents/Finance. :edit says the folder holds only Kira's own files, and the mount says it may not. Alternative: allow it and let :edit win, which risks a stranger's file reaching the editing role as Kira's words.
