# Make relay-tui read what a page shows from the arrangement, not from every card

## Context

Filed by triage's architect on 2026-11-17, after P1.

The abstraction at fault is relay-tui's `core.Board` (relay-tui.p1). Before
P1, `Board.Cards` was the board. Since P1 it is every card relay sent,
placed ones included, and what each page shows is worked out beside it:
`Placed`, `Listed` and `shownCards` filter `Cards` against `Pages`. Every
caller written before pages still reads `Cards` as "what the operator
sees", and the compiler cannot tell the two meanings apart.

Symptoms:

- relay#161: the status hint counts `len(a.Board.Cards)` (status.go:71),
  so it read "l board (1)" while the board showed "no cards". The pane
  head in `render/pane.go:258` counts the same way and is not in that
  issue.
- relay#164: the P1 bug where `keepBoardSelection` checked `b.Cards`
  instead of `b.shownCards()` is this class, and the rapid property did
  not catch it when it was put back.

Other readers of `b.Cards` (keeptyping.go, view.go, the confirm and links
lookups, `render.cardName`) want "a card by id", which is the right
meaning, but nothing in the type says so.

Related: relay#151 (a key acts on a cursor position, not on the target the
operator saw) lives in the same model. relay already sends each page's
`cards`, the board's included, in the arrangement.

## Options

1. Split the two meanings in the type. Keep cards by id in a private
   store with a `Card(id)` lookup, and expose what is shown only as
   `Shown(page)`, taken from the arrangement's `cards` list for that page,
   the board included. Drop `Placed` and `Listed`. Every count, draw and
   selection then goes through a page, and every old caller of `Cards`
   breaks at compile time, which finds the stragglers. It costs a pass
   over about twenty call sites and their tests.
2. Keep the fields, and add a property: for any arrangement, every count
   or list the status line and pane head show equals what the open page
   draws. It is cheaper, and it catches today's two symptoms, but each new
   reader of `Cards` still has to pick the right meaning.
3. Fold it into relay#151 option 1, where a key names its target by id
   among what the frame drew. That covers selection (relay#164) but not
   counts (relay#161).

Option 1 removes the class. relay#164's assertion is worth adding either
way, so it is related rather than blocked.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage (2026-11-17, after P1)

Placed now at P1. relay#161's miscount ("l board (1)" over an empty board) is a papercut Kira hits the first time she places a page, which blocks the phase under decision 7. Product picks option 1, because P2's form keys will be new readers of what a page shows, and they should start from `Shown(page)`. Include render/pane.go:258 and relay#164's assertion.

## Triage after P2 (2026-11-18, architect)

relay#216 is another symptom, so it is blocked on this issue. In
single-agent mode (`relay-tui -- relay acp <role>`) only hub.go sets
`Board.Page`, so once relay sends pages the board draws only the board
page's cards, and a card on another page shows nowhere. With option 1,
every draw goes through `Shown(page)`, and a client with no pages UI
decides in one place what it shows.
