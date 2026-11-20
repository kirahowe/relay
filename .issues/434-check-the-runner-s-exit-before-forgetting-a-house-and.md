# Check the runner's exit before forgetting a house, and refuse a scratch read with no matching state

## Context

## Acceptance criteria

- [ ] 

## Plan

## Log
From the adversarial review of P5b (a fresh agent standing in for Codex, 2026-11-20), minor, in scope, predates P5b:

shell.clj `down!` (~line 750) ignores the exit code of `rm --force`, deletes the state file anyway, and reports "Stopped… Its scratch files are gone." `read-scratch!` (shell.clj:949) reads the container by name and never checks state or spec. Scenario: a Books session takes in a memo quoting outside text and builds /scratch/budget.xlsx (label recorded); the operator runs `relay house down books` as the refusal text says; the runner fails to remove the container; a fresh Books session calls file_write on that file without running sh first; scratch labels read as [] and the contaminated file is written. Needs one runner failure, and the operator is told a falsehood. `retire-stale!` (~line 800) has the same pattern. Fix: check the exit code before deleting state; have read-scratch! refuse when state is missing or its spec doesn't match.

## Triage after P4 (2026-11-20, product)

Now. The architect names a broken guarantee here. Priority raised to P1 and the hold on its structural issue kept; that issue is placed now (P1) with this fix as its first step.
