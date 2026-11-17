Filed from phase P2 (2026-11-18).

Kind: minor. Lens: architecture. File: internal/a2ui/resolved.go.

Item as reported by the P2 review:

`boxBoundTo` is kept next to the new `fieldBoundTo` and the generic `boundTo`. If nothing but the old callers use it, it is a thin wrapper that adds indirection.

Suggested fix: Check whether `boxBoundTo` still has callers. If its callers are only the setInput check, keep it. Otherwise inline `s.boundTo(path, "CheckBox")`.

## Triage after P2 (2026-11-18, product)

Placed later (P2), blocked on relay#234. relay-tui's per-kind boundTo wrappers are the Go side of the same dispatch; settle them when relay#234 runs.
