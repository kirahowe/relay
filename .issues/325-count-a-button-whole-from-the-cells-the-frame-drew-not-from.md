# Count a button whole from the cells the frame drew, not from its row span

## Context

Filed by triage's architect on 2026-11-18, from P2e's leftovers
(relay#315).

The abstraction at fault is relay-tui's `buttonSpan`, which records only
the rows a button takes. `pane.go` lists a button in `cs.Whole` when
those rows are inside the window, and relay#315's arming clock reads
that list. Horizontal clipping happens after the span is recorded:
`row()` in `internal/render/a2ui.go` allots each child its `want` width,
then runs `fit` and `truncate` on what the child drew. The focused
button's "ready in a moment" note is appended to its last line inside
`button()`, so the drawn line is wider than its allotment and gets cut.
Whole cannot see that cut.

Symptoms:

- relay#322: a focused button in a Row loses its closing bracket to its
  wait note, and Whole still lists it.
- relay#323: the ui oracle was loosened to match `[ label` without the
  closing bracket because of relay#322.
- relay#319: no property ties Whole to the drawn text, so a cut like
  relay#322's passes every test.

Today the note sits after ` ]` and the label fits in `inner`, so the cut
takes the bracket and the note, not the label. The arming rule (relay#98,
decision 11) still holds. Any later change that clips a label sideways
would be counted whole without a test noticing, and relay#141's hit
testing needs the same drawn-cell fact.

## Options

1. Find each button in the finished frame: the renderer marks a
   button's cells, and Whole is the set of buttons whose whole label,
   both brackets included, is in the drawn window. Write relay#319's
   property against the stripped frame text. Draw the wait note on its
   own line or count it in `want`, so relay#322 goes away, and restore
   relay#323's oracle. Cost: a change to how render reports spans, and
   the property. It is a step toward relay#141.
2. Keep row spans, but have `row()` drop a child from Whole whenever
   `truncate` shortens one of its lines, and fix relay#322's layout.
   Smaller, but every other place that clips needs the same check.
3. Fix relay#322 alone and tighten relay#323. Cheapest. The next
   sideways clip is invisible again.

## Related

relay#98, relay#141, relay#315, relay#319, relay#322, relay#323.

## Acceptance criteria

- [ ] 

## Plan

## Log

- 2026-11-18 triage after P2e (relay#315), product: later, P2, option 1. Today the cut takes only the bracket and the wait note, so relay#98's rule holds and nothing breaks a guarantee. Option 1 removes the class and is a step toward relay#141. Do it in the next relay-tui phase that touches the renderer; relay#322's lost bracket is a small papercut in the meantime.

## Seen again

- 2026-11-19, from phase P2g (kind: deferred): relay#325 (buttons clipped in a Row) shows the same cut-after-drawing pattern. Not touched in P2g.
