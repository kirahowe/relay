# Decide whether first run adopts a folder that already holds relay.edn

Filed from phase P4 First run in the app (decision 16).

Kind: decision (a question for Kira, not triaged).

Report:
A directory that already holds a `relay.edn` is refused as a data folder, so a Mac that restores synced data cannot use first run for it. It must use `--data` or edit the config file by hand. The alternative is a confirmed 'use what's there'.

## Triage after P4 (2026-11-20, product)

Dropped, decided by product: refusing a folder that already holds relay.edn is the safe choice, and --data covers a restored or synced folder. A second Mac is outside E4's newcomer journey. File it again if Kira hits it.
