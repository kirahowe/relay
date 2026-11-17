Filed from phase P2 (2026-11-18).

Kind: minor. Lens: architecture. File: src/relay/surfaces.clj.

Item as reported by the P2 review:

Dead multi-select code. The catalog, the catalog JSON and the Go resolver allow only `mutuallyExclusive`, yet the `multiple?` / `"multipleSelection"` branches remain in the resolver (about line 823), in `unticked`, in `lines` (about line 995) and in cards.clj `:choice` (line 452). Nothing can reach them. This is speculative generality that the phase did not ask for.

Suggested fix: Remove the `multiple?` and `multipleSelection` paths and the `:multiple?` key in `:choices`, so one pick is the only case. Re-add them when the catalog gains the variant.

## Triage after P2 (2026-11-18, architect)

Blocked on relay#234: each reader of a surface dispatches on input kind
for itself, and this finding is one of those readers.
