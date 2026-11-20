# Make the runner, not a state file relay may lose, say which house containers exist and what their scratch holds

## Context

Filed by triage's architect on 2026-11-20, after P4 and P5b.

The abstraction at fault is relay.shell's per-house `container.edn`. It is
the only record of two things: that a house's container exists, and what
labels its /scratch has picked up (`:scratch-labels`). Relay treats the
file and the container as if they live and die together, but nothing makes
them do so.

- `down!` runs `rm --force`, ignores the exit code, deletes the state file
  anyway and reports "Stopped... Its scratch files are gone."
  `retire-stale!` does the same.
- `read-scratch!` reads the container by its name and never looks at the
  state or its spec. When the state file is missing it reads the scratch
  labels as `[]`, which is "clean", not "unknown".
- `retire-stale!` finds containers by walking the state directories, so a
  container that has no state directory (the old shared `relay-shell-<h>`
  after the move to per-role houses) is never removed.

So a container can outlive its state, and when relay then reads it, its
contamination is forgotten.

Symptoms:

- relay#434: one runner failure during `relay house down books` leaves a
  Books container whose /scratch holds a file built from outside text.
  The state is gone, so the next `file_write` from it reads labels `[]`
  and writes the file into Kira's trusted folder. The operator was told
  the scratch was gone.
- relay#435: the old shared-house state, lock and container are never
  cleaned up after P5b. A leak, with no exposure.

## Options

1. The runner says what exists. relay lists containers through the runner
   by a relay-owned label or name prefix, and reconciles that list with
   the state, never only the state. A state file is deleted only after
   the runner confirms the container is gone. A missing or mismatched
   state makes the container's scratch "unknown", which `read-scratch!`
   and `file_write` refuse (or treat as outside text), never "clean".
   This removes the class: lost state can't clear a label, and a
   container relay forgot is still found and retired. Cost: a runner
   `ls` call and its parsing, reconciliation in `retire-stale!` and the
   tick, the fail-closed read, and tests with a stub runner that fails
   `rm` and one that lists an orphan.
2. Patch the two paths. Check the `rm` exit in `down!` and
   `retire-stale!` and keep the state when it fails. `read-scratch!`
   refuses when the state is missing or its spec differs. A one-off
   cleanup for the old shared house. Less code, but the next container
   relay creates or names some other way can still leak or read as clean.
3. Fail closed only. `read-scratch!` refuses without matching state, and
   the leaks stay. This closes the label hole in #434 and leaves #435.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P4 (2026-11-20, product)

Now (P1). relay#434 breaks a guarantee and is held on this issue. Take option 1: a lost state file must never clear a label, and a container relay forgot must still be found. Land the fail-closed read first (missing or mismatched state reads as unknown, which read-scratch! and file_write refuse), since that alone closes #434's hole. The runner listing and reconciliation follow and close #435.
