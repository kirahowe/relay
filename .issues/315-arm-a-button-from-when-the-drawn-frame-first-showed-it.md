# Arm a button from when the drawn frame first showed it whole, kept in one place

## Context

Filed by triage's architect on 2026-11-18, after P2e's phase loop ran out
of fix rounds with a blocking finding left (relay#311).

The abstraction at fault is how relay-tui's core knows since when the
operator has seen a button's whole label. relay#98's rule needs that one
fact: a key presses a button only after its label has been on the screen,
unchanged by a role, for ArmDelay. The core does not hold it. It rebuilds
it from four pieces of state in internal/core/authority.go, each patched in
for one path:

- `App.Became`: when the focus reached the surface (relay#98's first rule).
- `Board.CardCame`: when the card came under its ArmRev (P2e, relay#306).
- `Board.Whole`: when each button was first drawn whole, with the first
  frame under a key stamped "since the card came" (P2e's fix round).
- `Board.Reveal`: how often the focused button came back on screen
  (relay#106 round 2), plus `RearmHub` for frames held while connecting
  (relay#106 round 3).

The shell sends a frame (`CardDrawn`) only while `WantsDrawn` asks, and not
at all while `frameDrawn()` is false (terminal too small, input held while
connecting). A missing frame therefore means "nothing known" in one field
and "not on screen" in another. Each review finds one more path where these
pieces disagree with what was on the screen:

- relay#106, rounds 1 to 3 (closed): a button scrolled away and brought
  back by a doubled key pressed at once; a resize or a too-tall button came
  into view without arming afresh; keys replayed after connecting armed
  from when they were typed; a terminal too small to draw still reported
  the button as shown. It landed after three rounds that each found one.
- P2e round 1: a button below the fold armed from CardCame when the cursor
  reached it (fixed by `Whole`).
- relay#311 (P2e round 2, blocking): a card not drawn when a role changed
  it, drawn an hour later, is stamped "whole since it came", so a Tab and a
  press 20 ms after the first real frame go through.
- relay#312: whether the core may assume a card's first frame shows it as
  it came. It is the assumption relay#311 breaks.

relay#141 (hit-testing: the finished frame lists the targets it drew) names
the same gap for visibility in general. Arming adds time to it.

## Options

1. One per-button "whole on screen since" in the core, fed by every frame.
   The shell sends what the finished frame drew after every render, always
   (no `WantsDrawn`), and a frame not drawn (too small, connecting) is a
   frame that shows nothing. The core keeps, per button id (card, ArmRev,
   component), the time it has been continuously whole; any frame that does
   not show it whole clears it, and a role's change gives a new id. A press
   is armed when that time is ArmDelay old. `Became`'s use for buttons,
   `CardCame`, `Whole`, `Reveal` and `RearmHub`'s button case go. This
   answers relay#312 (no assumption: no frame means not seen) and closes
   relay#311 with nothing to patch. It covers the Enter-save case of
   relay#306, since the button was on screen all along. Cost: rewrite of
   the arming half of authority.go and its tests, the shell sending a
   drawn-target list on every frame (a first step of relay#141), and a
   property that drives random keys, resizes, scrolls, role changes and
   undrawn frames and checks that no press is taken unless the button was
   whole in every frame of the last ArmDelay. Tests that send no frame when
   a card arrives must send one.
2. Go back to arming from when the focus reached the button (relay#98 as
   it was), exempting only the landing of an Enter-save on the button, the
   conservative reading noted on relay#306. Less state than today and the
   first-frame assumption goes, but `Reveal` and `RearmHub` stay, and so
   does the class relay#106 kept finding.
3. Patch relay#311 as filed (an `Unseen` mark on `Whole`) and keep the
   four fields. Cheapest now. The next path where a frame is missing or
   late is the next finding.

## Related

relay#98, relay#106, relay#141, relay#151, relay#306, relay#308,
relay#311, relay#312.

## Triage after P2e (2026-11-18, product)

Placed now (P1), option 1. It holds relay#311, which breaks relay#98's arming rule as decision 11 keeps it, and it answers relay#312. Option 1 changes no rule: it makes the core hold the one fact the rule needs, with no frame meaning not seen. It keeps decision 11's general reading (a button whole on screen for ArmDelay is pressable when the cursor reaches it). Options 2 and 3 keep the class relay#106 found three times and P2e found twice more.
