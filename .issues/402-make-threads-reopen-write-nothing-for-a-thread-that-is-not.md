Filed from phase P2i Threads (decision 15). Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay.p2i/src/relay/serve.clj

`_relay/threads/reopen` writes a thread/reopened event every time it is called, even for a thread that isn't retired. Two calls for thread 21 left two events in the log. Fix: Make reopen do nothing, and write nothing, when the thread is not retired.

## Triage after P2i (2026-11-19, product)

Placed later: an extra thread/reopened event in an append-only log is harmless. Fold it into #421 if that work touches reopen.
