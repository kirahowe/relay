Filed from phase P2f (2026-11-19). Kind: minor. Lens: architecture.
File: internal/render/hub.go

The focus model is unchanged in core, as the brief required. The renderer now maps BoxMain and BoxChat to one panel, and boxName returns 'Conversation' for BoxChat. That decision lives in render and not in core, and is only recorded in the log. Keys-to-intent stays pure, so this is not a violation. Fix: Confirm the P2f log states this as the focus-model note, as the summary says it does. Otherwise nothing.
