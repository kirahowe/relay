Filed from phase P2b (2026-11-18). Kind: deferred.

The help overlay is long (about 20 rows) and on a short terminal cuts its title row. A scrolling or paged help would fix it.

## Triage after P2b (2026-11-18, product)

Later (P3). relay-tui's floor is 80x24, where the overlay fits; it only clips below that.

## Seen again

- 2026-11-18 (from phase P2c, minor): In the help overlay at 120x40 the '?' help does not fit and its top is cut off: the title 'on a page · keys' and the j/k/g/G/pgup rows are lost, and since any key closes the help it cannot be scrolled. Only a 60-row window showed all of it. The help text is not new in P2c, but it is the help this phase moved onto core.Classify. Fix: let the help overlay scroll (j/k or pgup/pgdn before closing), or lay it out in two columns when taller than the pane, and check it at 80x24.
