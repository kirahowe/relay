Filed from phase P2 (2026-11-18).

Kind: minor. Lens: architecture. File: internal/core/hub.go.

Item as reported by the P2 review:

`moveCursor` and `switchPanel` each rebuild the roles and pages groups by filtering `ListRows()`, and the group-membership test `row.Page == (h.CursorPage != "")` is duplicated logic.

Suggested fix: Add one small helper, for example `h.panelRows(page bool) []ListRow`, and use it in both functions.

## Triage after P2 (2026-11-18, product)

Dropped. relay#215 (P1) rewrites moveCursor and switchPanel with one cursor per sidebar panel, so this duplication goes with it. If it survives, the relay#215 review will catch it.
