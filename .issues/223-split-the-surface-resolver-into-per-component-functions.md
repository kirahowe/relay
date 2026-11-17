Filed from phase P2 (2026-11-18).

Kind: minor. Lens: architecture. File: src/relay/surfaces.clj.

Item as reported by the P2 review:

The surface-resolver function grows by about 90 lines with two more inline `case` arms (TextField, ChoicePicker), plus the Button context handling. The file is now about 1200 lines, and the function is hard to review at that size.

Not required for this phase. Filed for later: split per-component resolution into private functions, such as `text-field` and `choice-picker`, taking the shared volatiles as a context map.

## Triage after P2 (2026-11-18, architect)

Blocked on relay#234: each reader of a surface dispatches on input kind
for itself, and this finding is one of those readers.
