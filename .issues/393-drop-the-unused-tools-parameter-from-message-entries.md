Filed from phase P2i Threads (decision 15). Kind: minor. Lens: architecture. File: src/relay/threads.clj

message-entries takes a `tools` parameter that it never uses, and entries builds the `tools` map before passing it in. The map is used only for tool_result entries. Fix: Drop the parameter from message-entries and its call site.

## Triage after P2i (2026-11-19, product)

Placed later: code tidiness, no effect Kira sees.
