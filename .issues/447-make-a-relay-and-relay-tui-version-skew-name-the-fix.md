# Make a relay and relay-tui version skew name the fix

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay.p4/src/relay/cli.clj

Report:
Before landing, bare `relay` from the relay.p4 checkout runs the sibling ../relay-tui/bin/relay-tui (old build), which dies with 'handshake: {"code":-32601,"message":"relay is not set up yet, so it answers only its setup."}'. Any relay/relay-tui version skew after an upgrade shows the same cryptic error.

Fix: Land and rebuild both together. Consider making the old-client error say 'update relay-tui to set relay up'.
