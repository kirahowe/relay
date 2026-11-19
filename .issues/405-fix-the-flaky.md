Filed from phase P2i Threads (decision 15). Kind: deferred. File: relay-tui render, convlayout.go

relay-tui render: TestPlanBottomKeepsTheInputAndCutsTheQueueToACount is flaky on the pristine base. It fails about one run in three with 'padding with only 17 rows left above of 18', and rapid then persists the failing case so later runs fail until testdata/rapid is deleted. This is in convlayout.go, which Kira is editing, so I did not touch it. File an issue. I removed the persisted .fail files.

## Seen again

- 2026-11-19 (from phase P2i Threads, deferred): Flaky render property test TestPlanBottomKeepsTheInputAndCutsTheQueueToACount (planBottom, convlayout area Kira is changing live) failed once and passed on rerun; not touched, file as an issue if it recurs

## Triage after P2i (2026-11-19, product)

Placed later: a flaky property test that rapid then persists fails every gate after it. Fix when convlayout.go is not being changed live.
