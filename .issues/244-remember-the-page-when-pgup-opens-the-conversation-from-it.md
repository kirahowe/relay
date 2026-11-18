Filed from phase P2b (2026-11-18). Kind: minor. Lens: dogfood.
File: relay-tui.p2b/internal/ui/hub.go

You lose your place when PgUp opens the conversation from a page. Under an open page, PgUp (also while typing in the chat) opens the whole conversation and closes the page. Esc then leaves the conversation box but never returns to the page. Confirmed: on Grants, `i`, type a draft, PgUp, then Esc three times, and the main area still shows the Steward conversation. The page and the focused control are gone, and the only way back is through the Pages box. It also drops you out of typing, while the brief says PgUp/PgDn scroll the conversation while typing.

Fix: Remember the page (and its control) when the conversation is opened from it, and make Esc from that conversation reopen the page: one level back. Optionally keep typing on when PgUp is pressed in the chat under a page.

## Seen again

- 2026-11-18, phase P2b (stumble): After PgUp then Esc the page does not return. The main area stays on the conversation, and you must go back through Pages to get the page. Nothing on screen says so. This is as the brief warned, but still a surprise.

- 2026-11-18: 2026-11-18, phase P2b (stumble, already filed as the PgUp minor above): After PgUp then Esc the page does not return. The main area stays on the conversation, and you must go back through Pages to get the page. Nothing on screen says so. This is as the brief warned, but still a surprise.

## Triage after P2b (2026-11-18, product)

Now (P1). Decision 9 says Esc goes back one level, and PgUp from the chat under a page is the way into the whole conversation, so Kira hits this whenever she shapes a page (E7, E8).
