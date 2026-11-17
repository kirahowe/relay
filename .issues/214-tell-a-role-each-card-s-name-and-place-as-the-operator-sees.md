# Tell a role each card's name and place as the operator sees them

## Context

Filed by triage's architect on 2026-11-17, after P1's fix run.

The abstraction at fault is what a role reads about a card. The wake
prompt's section (`relay.prompt/board`, fed by `relay.core/prompt-cards`
in relay.p1) is headed "# The operator's board" and lists every active
card as `card N: <title> (<kind>, ...)`, placed cards included, with no
word of the page they are on. The `cards` header (`relay.cards/header`)
gives the number, kind, rev and `[[card:N]]`, and no page either. What
the operator sees, a page called Grants in the sidebar, appears in
nothing the role reads. `resources/AGENTS.md` then asks the model to
translate in prose: "Never say 'board' for something you placed, and
never the words page, surface, card or tool."

Symptoms:

- relay#179: the reply said "on your board" and never named a page.
  relay#186's fix rewrote the guidance for it.
- relay#210: after that fix, the Clerk's reply still called the Grants
  page a "Grant applications board card" and said "tracker". The Clerk
  wakes on a memo, and its prompt calls the tracker a card on the
  operator's board, so the prose rule lost to the data in front of it.
  This is the second round of the same class.
- relay#167 (ready) asks for the card's page in the `cards` read tool
  and header. It is part of this fix, not a separate symptom.

Related: relay#205 asks Kira whether a reply may name the kind. It is
her call either way, but under option 1 the role only names a kind if
relay hands it one to copy. relay#180 and #199 are the client side of
`[[card:N]]` in replies. relay#198 is building one wake context, which
option 1 would read the arrangement into.

## Options

1. Hand the role the operator's names. `prompt-cards` and the `cards`
   header carry each card's place from the arrangement (`relay.places`).
   The prompt lists "In the operator's sidebar: Grants (card 12)" apart
   from "On the operator's board: ...", and the board heading covers only
   cards with no page. The guidance shrinks to one rule: name a thing as
   the list names it. This removes the class, because the words the role
   copies are already the operator's. It costs the prompt and labels
   tests (page titles carry their own labels, so I3-style label checks
   must include them), relay#167's header change, and one eval grader
   that fails a reply saying "board" or a kind for a placed card.
2. Prose only. Tighten the naming rule and repeat it in every role's
   instructions. It is the cheapest option, and it is what relay#186
   already did. relay#210 shows it does not hold for a role that reads
   its prompt more than its guidance.
3. Option 2 plus a grader in every keep-track eval case that fails a
   reply with relay's nouns. That measures the class but does not
   remove it.

Option 1 first.

## Acceptance criteria

- [ ] 

## Plan

## Log
- 2026-11-17 (triage after P1's fix run, product): placed now, ready at
  P1, option 1. relay#210 is the second round of the naming class after
  relay#186's prose fix, and a reply that names the wrong place sends a
  newcomer looking in the wrong place for the page E1 promises. relay#167
  goes in with it. If Kira answers relay#205 with "a reply may name the
  kind", loosen the grader's kind check and keep the rest.
