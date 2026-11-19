# Refuse formula cells in set-xlsx-cell! and style appended rows

Kind: minor. Lens: dogfood. File: resources/AGENTS.md.

## Context

set-xlsx-cell! on a formula cell silently does nothing: setting the Net total D5 (=SUM) to 9999 kept the formula and recalculated 2295.38. A date value is written as a text cell with General format, and a value in a new row gets no style, so the most common finance edit, adding a transaction, comes out as text dates, unformatted amounts and a SUM range that does not grow. None of this is reported. Fix: In the helper, refuse (or say so) when the target cell holds a formula, accept java.time.LocalDate and copy the style of the cell above. Document how to append a row and extend the dependent ranges.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log
