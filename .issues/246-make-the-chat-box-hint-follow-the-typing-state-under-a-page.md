Filed from phase P2b (2026-11-18). Kind: minor. Lens: dogfood.
File: relay-tui.p2b/internal/render/hub.go

The hint in the chat box contradicts the mode. While typing in the chat under a page (mode row 'TYPING enter send • esc stop typing'), the chat box's own hint line still says 'i to type to Steward · ? keys'. Confirmed every time I typed under the Grants page.

Fix: Under a page, pick the chat-box hint from the typing state, as the conversation view does ('ready · ctrl+j for a new line'), and show 'i to type to <owner>' only when the keys are outside the chat.

## Triage after P2b (2026-11-18, product)

Now (P1), blocked on relay#271. The hint contradicting the mode is a papercut Kira hits under every page. relay#271's option 1 has every hint read one mode value, which fixes this.

## Seen again

- 2026-11-18 (from phase P2c, minor): The conversation box hint reads 'Conversation: jk scroll • enter open', but Enter there starts typing. After a page is opened, or after the boxes-changed reset, the hint says 'enter act' while no control is focused and Enter does nothing.

## Triage after P2c (2026-11-18, architect)

relay#278 is this issue seen again after P2c's work on relay#271. The
hints are fixed strings on keymap rows, one per box (`Hinted("enter
open")` and `Hinted("enter act")` in internal/core/keymap.go). Enter's
intent in the conversation and on a page depends on state: a reference
chosen or not, a control focused or not. So relay#271's mode value alone
does not fix it. The hint needs to come from the intent Classify gives
Enter in the current state.
