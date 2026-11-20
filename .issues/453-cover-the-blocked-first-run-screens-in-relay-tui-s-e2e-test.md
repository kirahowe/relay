# Cover the blocked first-run screens in relay-tui's e2e test

Filed from phase P4 First run in the app (decision 16).

Kind: deferred.

Report:
relay-tui draws a blocked screen as a notice, as before, and was not changed. The e2e test does not cover the new blocked cases; relay's converse tests do.

## Triage after P4 (2026-11-20, product)

Later (P3). relay's converse tests cover the blocked cases. The e2e adds little until #472 makes the e2e run against the phase's relay.
