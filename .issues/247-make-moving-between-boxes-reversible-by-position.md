Filed from phase P2b (2026-11-18). Kind: minor. Lens: dogfood.
File: relay-tui.p2b/internal/core/focus.go

Moving between boxes is not reversible by position. From Chat, h goes to Pages, but from Pages, l goes to Main (the page or conversation), not back to Chat, even though Chat sits directly to the right of Pages at the bottom. Confirmed with the border highlight: Chat -h-> Pages -l-> Main. A user who presses h then l expects to be back in the chat.

Fix: In Step, choose the neighbour that overlaps vertically: Pages→right should go to Chat when Chat is beside Pages, Roles→right to Main. Or remember the box you came from for the opposite direction. Add a focus property test that h then l (and j then k) returns to the starting box wherever the layout allows.

## Triage after P2b (2026-11-18, product)

Now (P1). E7: moving by position has to be reversible, or hjkl stop feeling familiar. Kira would hit it within a minute of trying P2b.
