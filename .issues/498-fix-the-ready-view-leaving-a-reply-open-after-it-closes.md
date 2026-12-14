# Fix the ready view leaving a reply open after it closes

## Context

rapid found a counterexample to relay-tui's TestReadyInvariantsHoldForAnyRun on 2026-11-17: "a reply is open in a closed view". The ready view ends with Open:false while Sending is still 4 and the input is set, after a failed send ("Not sent.").

The failure file was only in the relay-tui.verify workspace, under the gitignored `internal/core/testdata/rapid/`. A copy is in iCloud Drive, "Machine wipe 2026-12/TestReadyInvariantsHoldForAnyRun-20261117230846-35158.fail". main still fails when that file is replayed. A fresh run of the property test passes, so random generation rarely finds this case.

## Acceptance criteria

- [ ] Replaying the saved failure file passes on main
- [ ] Closing the ready view with a reply open or sending leaves no reply open

## Plan

Copy the file into `internal/core/testdata/rapid/TestReadyInvariantsHoldForAnyRun/`, run `go test ./internal/core -run TestReadyInvariantsHoldForAnyRun`, and fix the close path.

## Log
