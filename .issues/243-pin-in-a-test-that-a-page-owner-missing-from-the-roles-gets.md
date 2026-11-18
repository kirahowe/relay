Filed from phase P2b (2026-11-18). Kind: minor. Lens: architecture.
File: relay-tui.p2b/internal/wire/relay.go

The wire layer checks the shape of each reference, but relay-tui does not check its kind against relay's list. Data decisions are correctly in relay: page owner comes from the wire, refs come from relay/refs, and the regex is gone. The one place that still decides something is `Core.ChatRole`, which returns "" when the owner is not in the client's role list. That is a client-side fallback, not an inference, but it should be pinned by a test.

Fix: Add a core test that a page whose owner is absent from the roles gets no chat, and that the owner never comes from the text drawn.

## Triage after P2b (2026-11-18, product)

Later (P2). Cheap, and it pins the decision 9 boundary: the page owner comes from the wire, never from what is drawn. Nothing breaks today.
