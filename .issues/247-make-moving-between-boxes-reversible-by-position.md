Filed from phase P2b (2026-11-18). Kind: minor. Lens: dogfood.
File: relay-tui.p2b/internal/core/focus.go

Moving between boxes is not reversible by position. From Chat, h goes to Pages, but from Pages, l goes to Main (the page or conversation), not back to Chat, even though Chat sits directly to the right of Pages at the bottom. Confirmed with the border highlight: Chat -h-> Pages -l-> Main. A user who presses h then l expects to be back in the chat.

Fix: In Step, choose the neighbour that overlaps vertically: Pages→right should go to Chat when Chat is beside Pages, Roles→right to Main. Or remember the box you came from for the opposite direction. Add a focus property test that h then l (and j then k) returns to the starting box wherever the layout allows.

## Triage after P2b (2026-11-18, product)

Now (P1). E7: moving by position has to be reversible, or hjkl stop feeling familiar. Kira would hit it within a minute of trying P2b.

## Seen again

- 2026-11-19, from phase P2g (kind: decision): reaching Pages from a conversation now takes Left then Down. The conversation fills the right side, so Left from it lands on Roles. Options: keep this, or make Left from a conversation land on whichever sidebar box was last used. The plain positional rule was kept.
- 2026-11-18 (from phase P2c, stumble): k at the top of a page silently leaves the page and moves focus to another box. In that state Enter opened the Clerk chat and then typed text in it, so 'Gamma' was sent to the Clerk, an unintended and unrelated role.
- 2026-11-18 (from phase P2c, stumble): Esc then h lands in different boxes depending on where you came from: Pages once, Roles another time, with the Conversation box in between. Getting back to the Pages list took trial and error, and a newcomer has no map of the boxes.
