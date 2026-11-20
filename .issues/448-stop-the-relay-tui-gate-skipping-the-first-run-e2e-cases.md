# Stop the relay-tui gate skipping the first-run e2e cases

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: correctness. File: /Users/kira/code/projects/relay-tui.p4/internal/ui/firstrun_e2e_test.go

Report:
The new end-to-end case for the stored-key screen, TestRealRelayFirstRunOverAStoredKeyGoesOnToTheFolder, is skipped in this workspace's gate, and so is the other first-run e2e case. The relay checkout defaults to ../../../relay (the -relay flag in relay_e2e_test.go:27), and that is the main checkout, which has no first run yet. The verify step for relay-tui does not pass the relay workspace in, so 'All passed' does not cover this fix. The cases pass when run with `go test ./internal/ui -run TestRealRelayFirstRun -args -relay /Users/kira/code/projects/relay.p4`: both passed in the reporter's run. Once both repos land on main as siblings, the default path will find a relay with first run and the cases will run.

Fix: After landing, check that the gate runs these cases and does not skip them. You could also have relay's verify pass `-relay <root>` to relay-tui's Go tests, or have the skip fail when verify asks for it, so a workspace gate can't skip them silently.

## Triage after P4 (2026-11-20, product)

Now. The architect names a broken guarantee here. Priority raised to P1 and the hold on its structural issue kept; that issue is placed now (P1) with this fix as its first step.
