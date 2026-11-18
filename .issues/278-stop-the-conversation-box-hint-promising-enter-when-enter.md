Kind: minor. Lens: dogfood. Came from phase P2c.
File: internal/render

In the conversation box the hint reads 'Conversation: jk scroll • enter open', but Enter there starts typing (decision 10). When a page has just been opened, or after the boxes-changed reset, the hint says 'enter act' while no control is focused and Enter does nothing. Fix: Have core give the hint from the actual Enter intent: 'enter type' in a conversation, and leave out 'enter act' when no control is focused (say 'j first control').

Possible overlap with #246 (same chat box hint, typing state). Filed as its own item; triage to decide.

## Triage after P2c (2026-11-18, architect)

Same symptom as relay#246's "Seen again" entry; see the note there for
the cause (fixed per-box hint strings in internal/core/keymap.go).

## Triage after P2c (2026-11-18, product)

Now, blocked on relay#271 with relay#246. The architect found the same cause as relay#246: fixed per-box hint strings. A hint that says enter opens when Enter types misleads her in every conversation (E7). relay#271's option 1 has every hint read one mode value.
