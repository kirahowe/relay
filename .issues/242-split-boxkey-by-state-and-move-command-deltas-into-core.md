Filed from phase P2b (2026-11-18). Kind: minor. Lens: architecture.
File: relay-tui.p2b/internal/ui/hub.go (boxKey)

boxKey is one long function that switches on state and command. It builds many inline map[core.Cmd]int and map[core.Cmd]core.TranscriptAction literals to turn a command into a delta, which is hard to read. It also puts the item-detail handling for the conversation inside the generic box dispatcher.

Fix: Move the delta and action lookups into small named helpers in core, such as Cmd.Delta() and Cmd.Transcript(). Split boxKey by state: listKey, conversationKey and outerKey.

## Triage after P2b (2026-11-18, product)

Later (P3). Readability of one function; nothing Kira sees. Do it after relay#271 changes the reducer's transitions, or with it.
