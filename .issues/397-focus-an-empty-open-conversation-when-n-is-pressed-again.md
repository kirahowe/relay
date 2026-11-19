Filed from phase P2i Threads (decision 15). Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p2i/internal/core/threads.go

Pressing n always opens a new empty conversation, each with its own agentloop process. Nine presses gave seven identical 'new conversati…' rows, which hit the eight-conversation cap. After that, n only says 'could not open the conversation: steward already h…'. Getting the slots back means ending each empty one with X. Fix: When n is pressed and the role already has an open conversation with no turns, focus that one instead of starting another, as Claude Code does with an unused session. Or have relay drop a conversation that ends with no turns.

## Seen again

- 2026-11-19 (from phase P2i Threads, stumble): With the cursor on Clerk or on a row under it, n starts a new conversation for Clerk, not the Steward. Nothing says which role n will use. Each press also leaves an empty 'new conversation' row on the list, and I found no way to remove it.
