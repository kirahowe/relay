# Make a press one relay step with a state every client is sent

## Context

Filed by triage's architect on 2026-11-18, after P2b.

The decision at fault is that a press on a form's button is an ordinary
memo and nothing more. `pressed` in src/relay/core.clj sends the owner a
memo and stops there. What happens next is left to three other places:

- When the owner wakes is left to `relay tick`, which `relay run` starts
  once a minute. Under `relay acp` alone nothing wakes it.
- Whether a press is still waiting is known only inside relay, as an
  unread memo with a `:press` key. relay uses it to refuse a second press,
  but sends clients nothing about it, so a client cannot draw it.
- What happens to the form's fields is an instruction in the memo body
  ("Record them where they belong, then clear the fields"), carried out by
  the model during a later wake.

Decision 9 says a press, and what happens to a form after one, are
relay's to decide, so that every client gets the same answer. Today a
client has no answer to draw, and the model makes the decision.

Symptoms:

- relay#235: the owner's turn starts up to a minute after the press, or
  never under `relay acp`.
- relay#236: nothing on screen says the press was sent or to whom. A
  second press is dropped, or refused in words that read like an error.
  The proposed fix would have relay-tui work out the pending state from
  what it sent, which decision 9 rules out.
- relay#230: the steward clears the form at the rev it reads, so a second
  entry Kira starts typing during the wake is erased with `data ""`.

Related: relay#209 (duplicate rows when the steward misreads the form),
relay#154 (relay settles a wake rather than a sequence the model
remembers), relay#249 (re-arming a button after a field is saved).

## Options

1. A press is one relay step. In the same transaction relay records the
   press memo, clears the fields named in the button's context (the memo
   already holds their values), marks the press pending on the card, and
   asks serve to wake the owner now instead of at the next tick. Clients
   are sent the pending state (who it went to, since when) with the card
   and draw it. relay clears it when the memo is taken up or closed. This
   removes the class: no client works out press state, and no model
   decides about the form. It costs a card field on the wire,
   docs/client-protocol.md, a wake trigger in serve, guidance and the
   eval case for the steward losing the "clear the fields" step, and a
   question to Kira, because it answers relay#230 the other way from
   that issue's recommendation.
2. Send the pending state and wake at once, but leave clearing to the
   steward. This fixes relay#235 and #236. relay#230's lost typing stays
   unless the steward's clear is checked against the rev the press saw,
   which needs its own refusal path.
3. Fix each symptom: an early tick in serve, a client-side "sent" label,
   and stronger guidance. This is cheapest, but the pending label would be
   a client guess that every client has to copy (decision 9), and the
   clear still races.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2b (2026-11-18, product)

Now (P1), option 1. It holds two guarantee issues (relay#230, #236) and relay#235, and decision 9 makes a press and the form after it relay's answer. Option 1 answers relay#230 the other way from its earlier recommendation, so that question goes to Kira with this one; build the pending state and the immediate wake while she answers, and the clear once she does.
