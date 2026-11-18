# Decide whether tracker column lines stay beside the grid header

Kind: deferred and decision. Came from phase P2e.

## Report

Tracker columns are selectable lines (Enter renames), so E's function is not lost. That adds a 'column X' line per column under the grid, repeating its header. The grid header and the new column lines duplicate each other.

Alternatives: drop column rename, or fold it into the grid header. A later pass could fold them.

## Question for Kira

Keep the column lines (and the duplicated header), drop column rename, or fold the rename into the grid header?

## Seen again

- 2026-11-18 (from phase P2e, deferred): The tracker's grid header and the new column lines duplicate each other; a later pass could fold them.


## Triage after P2e (2026-11-18, product)

Later (P3), decided by product rather than asked: keep the column lines as built, since they keep the rename decision 11 gives every title. The repeated header is a look papercut, not a missed goal. Fold the rename into the grid header in a later look pass, with a mock first, as Kira likes.
