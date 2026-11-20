# Reword the relay.edn header for a newcomer who never ran init

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay.p4/src/relay/setup.clj

Report:
The relay.edn that first run writes starts with ';; relay's settings, written by `relay init`' and says 'a routine relay init added'. Neither is true for a newcomer who never ran init.

Fix: Pass the origin to setup/render, or reword the header to 'written when relay was set up'.

## Triage after P4 (2026-11-20, product)

Later (P3). A comment in relay.edn. E4 means a newcomer need not open the file.
