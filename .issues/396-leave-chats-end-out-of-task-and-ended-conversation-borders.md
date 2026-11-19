Filed from phase P2i Threads (decision 15). Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p2i/internal/render/hub.go

The top border of a task view and of an ended conversation still says 'Chats end when you close this' (seen on 'task: Check hxxps…' and 'Retitling Declined'). Kira asked that tasks not be called chats. Fix: Leave the 'Chats end…' part out of the border when the main area shows a read-only thread.

## Seen again

- 2026-11-19 (from phase P2i Threads, stumble): The user asked that agent-started threads not be called chats or conversations. The task view still has the header 'Chats end when you close this', and the empty-state text says 'conversation'. The sidebar rows are labelled 'task: ...', which is consistent.
