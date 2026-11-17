# Give a page one slot instead of a stack the fold has to pick from

## Context

Filed by triage's architect on 2026-11-17, after P1.

The abstraction at fault is P1's page model in `relay.places` (in the
`relay.p1` workspace). The stored placement is a stack: `:entries` is an
ordered list of `{:card :place}` per page, `place` takes a `to` among a
page's cards, and archived cards keep their entries. The rule, though, is
one surface per page. `decide` enforces that rule against the raw entries,
and `arrangement` patches it after the fact with `take-last 1` over the
live entries. The two disagree whenever an archived card comes back, and
nothing stops one card having entries on two pages.

Symptoms:

- relay#162: `arrangement` shows the last entry in page order, not the
  newest placed, so a restore after a `to 0` place shows the older card
  and sends the newer one to the board.
- relay#163: placing a card that already has an entry on a page answers
  "no change" when another live surface outranks it there. The role is told
  the card is on the page while it sits on the board.
- relay#176: a card can be placed on two pages, because the stack allows it
  and `decide` does not check.
- relay#159: `to` had to be mapped from the shown pages onto the raw list,
  since pages whose surfaces are archived stay in `:pages`. The P1 code now
  does that mapping in `decide`. It is the same hidden-entry cost.
- relay#175 asks what archiving does to page entries. relay#172 asks
  whether a page holds one surface or a stack. Both questions exist
  because the model stores a stack and the rule says one.

I2 holds today: the arrangement names live surfaces only, at most once
per place. The cost is that each new op has to find its own way between
the stored stack and the shown slot.

## Options

1. A page is one slot. `place/added` on a page sets its card, replacing
   any card already there (the old card returns to the board), and placing
   a card anywhere takes it off any other page. `arrangement` reads the
   slot, and an archived card leaves its page empty and hidden. Restoring
   it gives the page back only while the slot still names it. This removes
   relay#162, #163 and #176 by construction, drops `to` within a page, and
   answers relay#172 with (a) and relay#176 with "one page per card". It
   costs a rewrite of `added`, `moved` and `removed` and their property
   tests. The P1 events are not on `main` yet, so no written log needs
   migrating.
2. Keep the stack, and give it one ranking: record `:seq` on each entry,
   and have one pure `shown-on` function that both `decide` and
   `arrangement` call. relay#162 and #163 go, and relay#176 needs its own
   refusal. It is the smallest change. Every later op still has to call
   the shared function, so the gap between stored and shown stays.
3. Make the stack real (relay#172 option b): a page draws all its live
   surfaces in order, and relay-tui draws a stack with keys to move
   between them. The rule then matches the model, and #162 and #163 stop
   being bugs. It costs relay-tui work in P1, and the choice is Kira's
   (relay#172).

Option 1 removes the class. It is consistent with relay#172 (a), which P1
built, but it settles relay#175 and #176 too, so product should ask Kira
about those together with this one.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Orchestrator's decision (2026-11-17)

Option 1, one slot per page. Placing replaces the page's card, and the old
card returns to the board. A card sits on at most one page, and an archived
card leaves its page hidden until it is restored. This is what P1 built and
what the slice needs, and it was cheap to choose: stacks would be a new place
value later. Kira may overrule it after trying the slice. Built in P1's fix
run.

## Triage after P3 (2026-11-17)

Now, P1. The orchestrator chose option 1 (one slot) on 2026-11-17, and the slice needs it: one surface holds the form and the list. It also removes relay#162, #163 and #176 by construction.
