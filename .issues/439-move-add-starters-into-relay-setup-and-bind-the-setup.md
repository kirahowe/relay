# Move add-starters! into relay.setup and bind the setup situation once

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: architecture. File: src/relay/cli.clj

Report:
relay init now calls firstrun-run/add-starters!, so a scripted-setup command depends on the ACP first-run shell namespace although the function is a setup concern (it uses relay.setup texts). cli.clj grows to about 1500 lines with first-run wiring, and setup-situation is computed twice on the dashboard path (cond guard and let).

Fix: Move add-starters! into relay.setup and have init and firstrun-run both call it; bind the situation once; consider moving first-run-state and first-run-dashboard! out of cli.clj.

## Triage after P4 (2026-11-20, product)

Later (P3). Code placement in cli.clj and relay.setup. Kira never sees it.
