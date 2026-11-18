# 2026-11-18 triage after P2e's relay#315 run

This is triage over the inbox after the phase loop that ran relay#315
(arm a button from when the drawn frame first showed it whole) to finish
P2e. The loop ran out of fix rounds. The one blocking item left was the
gate still running when the verify agent returned, not a defect in the
code. relay#315's fix sits in the relay-tui.p2e workspace, not committed
or integrated. The architect ran first. This entry records product's
placements. The plan is docs/plans/app.md.

## The architect's shared causes

- relay#324 (new). In factory's `skill/workflows/phase-loop.js` a model
  turn decides whether the gate passed. The verify step is a Haiku agent
  told to run `lockf ... bb test` in the background. When it returns
  before the run ends, the unknown result counts as a new blocking gate
  failure and uses up a fix round. The loop never reads factory.edn's
  `:full-gate` (`bb verify`), so every phase leaves it to the
  coordinator. Symptoms: relay#232 (P2 and P2e), relay#168 (P1, P2),
  relay#255 (P2b, P2c, P2d, and P2e twice). Related, not blocked:
  relay#228, #283 and #170, where commit or integrate came back to the
  coordinator by hand. Options: (1) run the gate as code, with a
  blocking bb task that writes one result file, an unfinished result
  meaning "run again", and the loop running `:full-gate` before Commit;
  (2) keep verify as an agent that must not return without the EXIT
  line; (3) keep as is.
- relay#325 (new). relay-tui's `buttonSpan` records only a button's
  rows, and `cs.Whole` lists a button when those rows are in the window.
  `row()` in `internal/render/a2ui.go` then cuts each child's line to its
  width, and the focused button's wait note is appended inside
  `button()`, so the cut takes the closing bracket and Whole cannot see
  it. Symptoms: relay#322, relay#323, relay#319. Today the label itself
  is never cut, so relay#98's rule holds. Options: (1) find each button
  in the finished frame from the cells the renderer marked; (2) drop a
  child from Whole whenever `truncate` shortens it; (3) fix relay#322
  alone.

## Guarantees the architect named

None of these was in the inbox, so their placement stands.

- relay#311: relay#98's arming rule, kept by decision 11. Still broken on
  main, because relay#315's fix is not committed. Blocked on relay#315,
  which is ready at P1. Its own priority still reads P2; it moves with
  relay#315.
- relay#148: E6 and the lookalike line, a button label holding `] [`.
  The fix is in the uncommitted P2e workspace. Ready at P1.
- relay#314: the same guarantee for bracket lookalikes outside Ps/Pe.
  Ready at P1. Its reach is still Kira's question (below).
- relay#239: a blank `--data` falls back to the live data directory.
  Ready at P1.
- relay#274: decision 9, two callers pass a nil main role. Latent. Ready
  at P1.
- relay#290: a stray letter retitled a role-written page. Blocked on
  relay#271 at P1.
- relay#217: role-written page titles can draw as relay's chrome.
  Blocked on relay#233 at P1.
- relay#91: consent for ACP clients without relay/review. Ready at P1.

## Placements

### Now (ready, P1)

- relay#324, option 1: a slow gate cost P2e its last fix round, so the
  fixes for relay#311 and relay#148 are still not on main. Every phase
  since P1 has deferred `bb verify`. That is how relay#64 got past review
  on `bb test` alone. Options 2 and 3 still let a model decide whether a
  run finished. It holds relay#232, #168 and #255.

### Later (ready, P2)

- relay#325, option 1: the label is never cut today, so relay#98's rule
  holds and no guarantee breaks. Option 1 removes the class and is a step
  toward relay#141. Do it in the next relay-tui phase that touches the
  renderer. Until then relay#322's lost bracket is a small papercut, seen
  only while the wait note shows.
- relay#318: a missing test, not a bug. It guards P2e's done-criterion,
  that a press goes through once the wait has passed.
- relay#320: the try_it line in P2e's log does not match the screen.
  That log has not landed, so the coordinator can apply the suggested
  wording when it commits P2e, and Kira tries P2e from correct steps.

### Later (ready, P3)

- relay#316: a comment's wrap in authority.go. Kira never sees it. Fold
  it into the next change to that file.
- relay#317: unused bookkeeping with no visible effect. Do it with
  relay#308's split, when arming moves out of board.go.

### Dropped

- relay#321: the status tick redraws an unchanged frame while a focused
  button is off screen. Nothing Kira sees or waits on comes of it.
  Refile if it ever shows as flicker or CPU use.

### For Kira

No new question. relay#314's question from the earlier P2e triage is
still open: how far should the lookalike check on a role's button label
reach beyond Unicode's bracket classes (Ps/Pe)? Recommendation: use
Unicode's confusables data (UTS #39) for the bracket glyphs relay-tui
draws, rather than a hand list. Changing course later is cheap, since
the check sits in one label filter with its tests.

## Next

First land P2e. Its code is waiting only on a finished gate. The
coordinator runs `bb test` and `bb verify` to a finished result by hand,
commits and integrates the relay and relay-tui P2e workspaces (applying
relay#320's wording to the log), and hands P2e to Kira to try. That
closes relay#311 and relay#148 on main. Then dispatch relay#324 option 1
in factory before the next phase, so later phases stop losing a fix
round to a slow gate and stop deferring the full gate. relay#325 can
join the next relay-tui phase. None of this waits on Kira. relay#314
waits on her answer, and stays at Ps/Pe until then.
