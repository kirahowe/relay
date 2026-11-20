# Remove the unused strict require from firstrun_run

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: architecture. File: src/relay/firstrun_run.clj

Report:
The require of relay.json :as strict is unused.

Fix: Remove it from the ns form.

## Triage after P4 (2026-11-20, product)

Later (P3). An unused require. Take it with #439.
