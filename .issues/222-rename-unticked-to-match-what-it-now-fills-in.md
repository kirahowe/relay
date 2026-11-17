Filed from phase P2 (2026-11-18).

Kind: minor. Lens: architecture. File: src/relay/surfaces.clj.

Item as reported by the P2 review:

`unticked` now also fills in the longest text and the longest pick. The name, its docstring in cards.clj (line 221) and the comments that say 'all its boxes unticked' no longer describe it. The `:text` and `:choice` cases, plus the `longest` binding inside the function, make it a mini-dispatch on input kind.

Suggested fix: Rename it to something like `at-longest` and update the cards.clj docstring and the comments. Optionally move the per-kind longest value next to the `:inputs` kinds.

## Triage after P2 (2026-11-18, architect)

Blocked on relay#234: each reader of a surface dispatches on input kind
for itself, and this finding is one of those readers.
