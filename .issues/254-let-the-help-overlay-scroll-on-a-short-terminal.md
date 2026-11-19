Filed from phase P2b (2026-11-18). Kind: deferred.

The help overlay is long (about 20 rows) and on a short terminal cuts its title row. A scrolling or paged help would fix it.

## Triage after P2b (2026-11-18, product)

Later (P3). relay-tui's floor is 80x24, where the overlay fits; it only clips below that.

## Seen again

- 2026-11-18 (from phase P2c, minor): In the help overlay at 120x40 the '?' help does not fit and its top is cut off: the title 'on a page · keys' and the j/k/g/G/pgup rows are lost, and since any key closes the help it cannot be scrolled. Only a 60-row window showed all of it. The help text is not new in P2c, but it is the help this phase moved onto core.Classify. Fix: let the help overlay scroll (j/k or pgup/pgdn before closing), or lay it out in two columns when taller than the pane, and check it at 80x24.

- 2026-11-18 (from phase P2e, minor): On a page at 120x40, the '?' overlay cuts off its top rows, including the start of the Enter row, so the key P2e is built around is the one you cannot read. It shows in full at 120x60. Fix: file the clipped help overlay here (it needs to scroll or fit at 80x24). The Enter-row text is a separate issue.

- 2026-11-18, from phase P2e (kind: minor): The keys overlay on a page is clipped at the top with no way to scroll it. At 120x40 the header and the j/k/g/G/pgup/pgdown rows are cut off, along with the first line of the Enter row that relay#309 just reworded. At 80x24, the supported minimum, only ctrl+t through '?' show, so no Enter, Space or Tab rows at all. This probably predates P2e, but it hides the #309 fix at ordinary sizes. Fix: File an inbox issue: make the help overlay scroll (j/k inside it) or anchor it at the top, and add a golden at 80x24 that shows the Enter row.

- 2026-11-19 (from phase P2i Threads, minor): The help box at 80x24 is cut off at the top, so its first rows, including the 'n new' row, can't be seen. It was already cut before this phase; the new 'task:' legend line cuts one more row. Make the help scroll or fit 24 rows. (The 'i type' hint on a read-only focused task is in the same item: leave it out when the focused thread is read-only.)
