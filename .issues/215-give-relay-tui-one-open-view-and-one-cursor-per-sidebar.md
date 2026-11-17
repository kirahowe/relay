# Give relay-tui one open view and one cursor per sidebar panel

## Context

Filed by triage's architect on 2026-11-17, after P1's fix run.

The abstraction at fault is how relay-tui's `core.Hub` (relay-tui.p1,
internal/core/hub.go) says what the main area shows and what the list
has selected. P1 added pages beside the role model rather than into it:

- What is open is two fields. `Hub.Focus` is the role whose
  conversation is on screen, and `App.Board.Page` is the open page.
  Opening a page sets `Board.Page` and leaves `Focus` as it was.
- The selection is two more. `Cursor` is a role and `CursorPage` a page,
  and `ListRows` puts both kinds in one list that `moveCursor` wraps
  around. `settlePage`, `clampPageCursor`, `focus` and the `h` key each
  set some of the four, so where the cursor lands depends on which ran
  last.

Readers written before pages still read `Focus` as "what is on screen".
`topBar` (render/hub.go) prints the `Focus` role's name, and the Roles
panel bolds it, whatever page is open.

Symptoms:

- relay#206: with Grants or the Board open, the title bar read "relay
  Clerk" and the Roles panel showed Clerk selected, as though the page
  were Clerk's.
- relay#182: the Roles and Pages panels share one cursor that wraps
  (Clerk, Scout, Steward, Board, Grants). After Esc then h it starts on
  an unpredictable item, and the walk opened Clerk, Scout and Board
  while aiming for Grants.

Related: relay#187 split `Board.Cards` the same way for cards, and
relay#151 asks that a key act on the target the operator saw. relay#207
(the Pages count leaves out the Board) is a separate one-line choice in
`pagesPanel`.

## Options

1. One value for what is open, and one cursor per panel. `Hub.Open` is
   a role's conversation or a page id, never both, and the title bar,
   the Roles bold and the Pages highlight all read it. The Roles and
   Pages panels each keep their own cursor and stop at their ends, with
   a key to move between panels that the help overlay lists. Old
   readers of `Focus` break at compile time. This removes the class. It
   costs a pass over the hub reducer, render/hub.go and the key and
   page tests, and the rapid property gains an assertion that the title
   bar names what the main area draws.
2. Keep the fields, and have `topBar` and the Roles panel check
   `Board.OpenPage()` first. Stop the wrap at the Roles/Pages boundary.
   It is cheap and fixes both symptoms, but each new reader of `Focus`
   has to remember the page case.
3. Option 2 plus a property over key sequences: the title bar and the
   highlighted row always name what the main area draws, and `h` lands
   the cursor on it. It catches regressions without changing the model.

Option 1 first. P2's form keys are new readers of "what is open", so
they would start from one value.

## Acceptance criteria

- [ ] 

## Plan

## Log
- 2026-11-17 (triage after P1's fix run, product): placed now, ready at
  P1, option 1. Kira sees "relay  Clerk" over every page she opens
  (relay#206), and the shared wrapping cursor made the walk miss Grants
  (relay#182). Both are papercuts she hits trying P1, so decision 7
  blocks the phase on them. P2's form keys read "what is open" too, so
  they should start from one value. relay#207's count can go in the same
  pagesPanel pass.
