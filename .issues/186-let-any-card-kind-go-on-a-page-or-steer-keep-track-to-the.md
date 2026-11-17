# Let any card kind go on a page, or steer keep-track to the one kind that can

## Context

Filed by triage's architect on 2026-11-17, after P1.

The decision at fault is P1's rule that only a surface can be placed:
`relay.places/live?` requires `(= "surface" (:kind c))`, and `decide`
refuses anything else with "Only a screen a role lays out itself is
placed". relay still has four card kinds, though, and the steward's
guidance in `resources/AGENTS.md` (relay.p1) pulls both ways for the same
request:

- "The operator's board" says to make a card "when the operator ... asks
  you to keep track of something", and "when the steps are one flat list,
  a tracker's grid or a note, use that kind, since it is less to keep
  right."
- The new keep-track paragraph says to lay it out as a surface and add it
  with `place`.
- One paragraph says to tell the operator "I've set up Grants, in your
  sidebar". The next says to call a card "something on their board".

The steward followed the first rule, a tracker with `place`, and the tool
refused it. It then dropped `place`, and the reply followed the board
wording.

Symptoms, all from the P1 experience walk:

- relay#177: E1 missed. No Grants page appeared, and the tracker went to
  the board.
- relay#178: the guidance and the tool disagree about what can be placed,
  and the refusal showed only as a vague "failed" line.
- relay#179: the reply said "on your board" and never named a page.

Related: relay#181 (the fallback tracker was empty, though the reply
described four stages) may come from the same retry. relay#102 asks
whether checklist, tracker and note become built-in surfaces, which is
option 3 below. relay#174 asks Kira when the steward should place without
being asked.

## Options

1. Let any active card be placed. `live?` checks `cards/active?` only,
   and relay-tui draws a placed checklist, tracker or note at full width
   with the renderer it already has. The guidance keeps its "use the
   simpler kind" rule, and keep-track only adds `place`. This removes the
   class: no kind is refused, so guidance and tool cannot disagree about
   kinds. It costs a change to the I2 property's generators, a relay-tui
   page view for the three older kinds, and one eval foil that places a
   tracker. P2's form needs a surface either way.
2. Keep surfaces only, and make the guidance say so in one place. Keep-
   track always means a surface, the "use that kind" sentence is limited
   to the board, the board wording gets an exception for placed things,
   and the refusal names the fix ("lay it out yourself as a surface"). It
   is the cheapest option. The class stays: every future guidance edit has
   to remember the kind rule, and Haiku may still reach for a tracker.
3. Fold checklist, tracker and note into built-in surfaces (relay#102), so
   that one kind exists. This removes the class at its root and matches
   decision 2's "a surface can be placed". It is the largest change, and
   Kira said relay#102 waits for real use of role-built surfaces.

Option 1 removes the class at P1's scale. Whatever is chosen, the
keep-track eval case's live runs (relay#165) should come after it, since
none has been run yet.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage (2026-11-17, after P1)

Placed now at P1: it holds relay#177, a broken first slice (E1). Product picks option 1. E1 should not depend on Haiku choosing the right kind, and with any active card placeable the keep-track request lands on a page whichever kind the steward builds. The guidance still has to say, in one place, that keep-track adds `place` and that the reply names the page in the sidebar (relay#179). P2 adds the form, and with it the guidance that a form means a surface. Run relay#165's live evals after this lands.
