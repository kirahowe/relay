# Give single-agent mode the hub's layout and keymap, or drop it

## Context

Filed by triage's architect on 2026-11-18, after P2b.

The decision at fault is that P2b applied decision 9's layout and keys
to hub mode only. Single-agent mode (a plain ACP agent that is not
relay's hub) keeps the side workspace pane and the old classifiers in
internal/ui/keys.go (`ClassifyMoving`, `ClassifyPane`, `ClassifyBoard` and
others), while hub mode classifies through `core.Classify` in
internal/core/keymap.go. The two modes share render and key code, so the
pane's remnants and the old classifiers stay reachable from hub mode, and
code that is dead for one mode is live for the other.

Symptoms:

- relay#241: two keymap sources. Hub mode still calls `ClassifyMoving`,
  `ClassifyReady` and `ClassifyEnd`, so P2b's "one keymap in one place" holds
  only for boxes and pages.
- relay#245: the Board page header in hub mode draws the pane's
  "b workspace N" chip, and b does nothing there.
- relay#250: single-agent mode still has the pane, l, b and the old pane
  keys.
- relay#253: `PaneSideKeys`, `ClassifyPane` and the items view stay because
  single mode shares them.

Related: relay#240 (dead hub-pane functions, which can go on their own),
relay#242 (boxKey split by state), relay#141 (hit-testing in both modes).

## Options

1. Convert single-agent mode to decision 9: no pane, the same boxes, and
   every key classified in core/keymap.go. Then delete the ui classifiers
   and pane code. This removes the class with one keymap and one layout.
   It costs a pass over single-agent view and its tests, and the help,
   README and keymap tests for that mode.
2. Drop single-agent mode. Decision 9 says relay-tui need not be a generic
   ACP client. This also removes the class, and it is the smallest change.
   It costs the ability to point relay-tui at another ACP agent, which
   Kira should confirm.
3. Fence the modes: move single-agent mode's pane and classifiers into a
   package hub mode cannot import, and leave it as is. This is cheap and
   stops remnants like relay#245, but two keymaps stay, and E7 is not met
   in single mode.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2b (2026-11-18, product)

Question for Kira. Recommendation: option 2, drop single-agent mode. Decision 9 says relay-tui need not be a generic ACP client, and it removes the second keymap and the pane code (relay#241, #245, #250, #253) in the smallest change. Changing course later means rebuilding single-agent mode on decision 9's layout (option 1), roughly the cost option 1 has now. Its four symptoms stay at P2 until she answers.

## Triage after P2c (2026-11-18, product)

Now. Kira answered in decision 10: option 2, drop single-agent mode (one layout, one keymap). P2c deleted the mode; relay#294 takes the leftovers. Move to review when P2c lands.
