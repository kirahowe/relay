# Define each form input kind once, for every reader in surfaces and cards

## Context

Filed by triage's architect on 2026-11-18, after P2.

The abstraction at fault is how relay knows what an input on a surface
is. P2 added TextField and ChoicePicker beside CheckBox, and each reader
of a surface dispatches on the component type for itself. In relay.p2's
src/relay/surfaces.clj:

- the resolver checks each input in an inline `case` arm (about line 800
  for TextField, 819 for ChoicePicker) and records ChoicePicker's options
  in a `choices` volatile;
- `unticked` (line 918) works out each kind's longest value, for the
  size limits;
- the text forms (about lines 956 and 991) and `to-a2ui` (about line
  1059) each have their own arm per kind.

src/relay/cards.clj's press check (lines 441 to 478) dispatches again, on
`:choice` and the rest, and reaches into surfaces' private `path-text` to
find what is bound at a path. relay-tui.p2 does the same on its side:
`boxBoundTo`, `fieldBoundTo` and `boundTo` in internal/a2ui/resolved.go.

Symptoms, all from P2's review:

- relay#220: the `multipleSelection` branches are dead in four of those
  places, because the catalog allows only `mutuallyExclusive` and no one
  place says so.
- relay#222: `unticked` has become a dispatch on input kind under a name
  that says checkboxes.
- relay#223: the resolver grew by about 90 lines of inline arms.
- relay#226: cards calls the private `surfaces/path-text`, which JVM
  Clojure refuses. The suggested fix is a public `input-kind` lookup,
  which is this issue's option 1 in small.

Related: relay#221 (the `to-a2ui` tail), relay#225 (Go's per-kind
`boundTo` wrappers), and relay#227 (multipleSelection and longText would
be a new entry here rather than an edit in every reader).

## Options

1. One table of input kinds in surfaces, keyed by component type, with
   what each kind needs: how to check it, its longest value, how it reads
   as text and on the wire, and how a press value is checked. The resolver
   records each resolved input by path, and surfaces exposes a public
   lookup (`input-at shown path`) that cards' press check calls. The dead
   multi-select arms go, and a new kind is one entry. It costs a refactor
   of about 300 lines with the existing forms and buttons tests as the
   net, and is the only option that removes the class.
2. Split the resolver into private per-component functions (relay#223)
   and make `path-text` public (relay#226). That makes the file easier to
   read, but each reader still has its own dispatch.
3. Fix the four symptoms one by one. Cheapest today, and the next kind
   (relay#227) brings the same review findings back.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2 (2026-11-18, product)

Placed later at P2, option 1 when it runs. Nothing Kira sees is broken and bb loads the private call (relay#226). It should land before another input kind (relay#227), so the next kind is one entry.
