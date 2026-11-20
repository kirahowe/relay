# Fix the relay.acp-test teardown race with a background naming run

Filed from phase P4 First run in the app (decision 16).

Kind: deferred.

Report:
relay.acp-test/a-conversation-s-calls-run-and-the-client-is-asked-nothing flaked once (a teardown race while a background naming run still wrote into the scratch directory). Worth an issue.

## Seen again

- 2026-11-20 (P4 First run in the app, decision 16): The intermittent relay.acp-test DirectoryNotEmptyException cleanup race: not reproduced, not fixed. Kind: deferred.

## Triage after P4 (2026-11-20, product)

Later (P3). A test teardown flake, seen once. Pick it up if it recurs in a gate.
