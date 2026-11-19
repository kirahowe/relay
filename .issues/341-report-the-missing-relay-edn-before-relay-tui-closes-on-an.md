Filed from phase P2f (2026-11-19). Kind: stumble. From phase P2f.

Starting relay-tui on an uninitialised data dir briefly shows the TUI, then exits with an EOF handshake error and only afterwards names the real cause ('Run `relay init`'). The cause should come first.

## Triage (2026-11-19, after P2f)

Placed later (P2). Real and confusing, but only a newcomer on an empty data dir meets it, and P4's first run in the app replaces this path. Fold it into P4 with relay#339; if relay init stays as a path, the cause must print before the TUI starts.
