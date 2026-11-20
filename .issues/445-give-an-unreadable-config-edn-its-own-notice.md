# Give an unreadable config.edn its own notice

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay.p4/src/relay/firstrun_run.clj

Report:
An unreadable config.edn (an EDN syntax error such as '{:data') gives the same notice as one with no :data: 'it does not say where the data is... Add {:data "~/relay"}'. That points the user at the wrong problem.

Fix: Use a separate :why for :unreadable: 'relay cannot read <file>: fix it or move it away.'

## Triage after P4 (2026-11-20, product)

Later (P3). Only a hand-edited, broken config.edn reaches it, which is not the newcomer's path.
