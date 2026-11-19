# Make the write and undo wording match each case

Kind: minor. Lens: dogfood. File: src/relay/edit.clj.

## Context

Some wording is wrong or confusing. written-text says "The old version is kept." for a newly made file. Undo of a changed new file says "restore the older one yourself" when there is none. `relay undo 99` says "There is no move 99". A missing /scratch file is reported as "it is not a plain file". The short `relay help` still says undo puts back "files that were moved". Fix: Branch the texts on :existed. Make the unknown-number refusal say "no write or move" and the missing source say "does not exist". Update the short help line.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log
