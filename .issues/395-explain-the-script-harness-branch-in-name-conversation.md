Filed from phase P2i Threads (decision 15). Kind: minor. Lens: architecture. File: src/relay/thread_files.clj

name-conversation! has a branch that checks for a `:script` harness and reads `:said` from the report. That is test-stand-in knowledge inside production code at the shell edge, and it is not obvious from the docstring. Fix: Add a comment saying the script harness has no transcript file. Alternatively, have the script harness's wake-report supply the transcript so the branch can go.

## Triage after P2i (2026-11-19, product)

Placed later: code tidiness, no effect Kira sees.
