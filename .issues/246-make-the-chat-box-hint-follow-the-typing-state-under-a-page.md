Filed from phase P2b (2026-11-18). Kind: minor. Lens: dogfood.
File: relay-tui.p2b/internal/render/hub.go

The hint in the chat box contradicts the mode. While typing in the chat under a page (mode row 'TYPING enter send • esc stop typing'), the chat box's own hint line still says 'i to type to Steward · ? keys'. Confirmed every time I typed under the Grants page.

Fix: Under a page, pick the chat-box hint from the typing state, as the conversation view does ('ready · ctrl+j for a new line'), and show 'i to type to <owner>' only when the keys are outside the chat.

## Triage after P2b (2026-11-18, product)

Now (P1), blocked on relay#271. The hint contradicting the mode is a papercut Kira hits under every page. relay#271's option 1 has every hint read one mode value, which fixes this.
