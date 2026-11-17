Filed from phase P2 (2026-11-18).

Kind: minor. Lens: architecture. File: src/relay/surfaces.clj.

Item as reported by the P2 review:

In the `to-a2ui` tail (the `dataModel` reduce), the new comment and the `"dataModel"` line are indented out of alignment with the sibling map keys. The `"dataModel"` line is also an inline reduce inside a map literal, which hurts readability.

Suggested fix: Fix the indentation, and pull the reduce out into a small named helper, for example `safe-texts`, bound in the let.

## Triage after P2 (2026-11-18, product)

Placed later (P2), blocked on relay#234. The to-a2ui tail is one of the per-kind readers relay#234's table replaces; tidy it there.
