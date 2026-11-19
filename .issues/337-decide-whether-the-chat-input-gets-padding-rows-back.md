Filed from phase P2f (2026-11-19). Kind: decision. From phase P2f.
Question for Kira. Options with a recommendation are below.

Input block padding: the input has no tinted padding row above or below, unlike a sent message, to save rows at 80x24. Option: add the padding back where height allows.

## Triage (2026-11-19, after P2f)

Placed later (P2), decided by product, not asked. Decision 12 says the input is drawn in the tinted block a sent message has, so add the padding rows back where height allows and give them up first at 80x24. Carry it as a part in relay#343's layout step.

## Seen again

- 2026-11-19, from phase P2g (kind: decision): thresholds chosen: the page keeps 8 content rows under a chat (`pageMinRows`), and the input padding needs 18 rows left above it (`padKeepRows`). Padding is off at 80x24, appears from 25 rows in a conversation and from 30 under a page. Kira to say if she wants different numbers.
