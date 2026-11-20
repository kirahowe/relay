# Mark role-written titles in relay-tui's chrome instead of refusing names one by one

## Context

Filed by triage's architect on 2026-11-18, after P2.

The decision at fault is how relay keeps a page title from passing as
relay's own chrome (E6, and the threat model's lookalike clause). A page
title is text a role writes, and outside text can shape it. relay-tui
draws it in relay's own frame: as a row in the PAGES panel next to relay's
Board row, and in the panel border where a role name sits
(render/hub.go). Nothing in how it is drawn says a role wrote it. The only
defence is a list of names relay refuses, compared after a fold
(`relay.places` `title!`, which refuses a title that folds to "board").

Each review finds another way past the list:

- relay#156 (P1 dogfood): "Board" and "board" made a second Board row, and
  "Grants" with U+200B or a fullwidth letter made a twin page. The fix
  reserved "board" and added hidden-character and compatibility folding.
- relay#217 (P1 adversarial review, after that fix): "Board." and B with a
  combining low line still pass. So do role ids and titles ("steward") and
  panel names ("Roles", "Pages"). relay-tui also drops the outsider flag
  the wire sends for a title.
- relay#218: the outsider flag a title carries comes from the event that
  first made the page. A later placing from a session with outside labels
  leaves it clean.

That is two rounds of the same kind of defect. A deny-list has to predict
every string that reads like chrome, which is the same guessing about a
reader that relay#152 sets out to stop. relay#201 tests the list with
properties; it would check whatever rule this issue settles on.

Related: relay#148 (a button label holding "] [" reads as two buttons) is
the same shape inside a surface: role text inside delimiters relay draws,
with nothing the text cannot forge. relay#205 and relay#214 cover how a
reply names a page.

## Options

1. Draw every role-written title so that no title can look like relay's
   rows. For example, relay's own rows (Board, the panel names) get a
   style or glyph no title can produce, since control characters are
   already stripped, and each role-built page row shows its owner, with
   the outsider mark when the title or its latest placing carries outside
   labels (relay#218). Keep the fold only to stop twin pages. This removes
   the class: a new reserved word needs no new rule. It costs a change to
   the PAGES panel, the border title and the wire title (owner, and labels
   from the latest placing), and a look Kira should see before it lands.
2. Keep the deny-list and widen it: a confusables skeleton (Unicode
   UTS #39) over the title, punctuation and combining marks stripped, and
   every role id, role title and panel name reserved, plus the outsider
   mark. It is cheaper now and stays inside `relay.places`, but each new
   piece of chrome needs another entry, and the skeleton tables change
   between Unicode versions.
3. Narrow what a title may hold: letters, digits and spaces from one
   script, a length limit, and the reserved names. Simple to check and to
   property-test, but it refuses titles Kira might write in another
   language or with punctuation, and the reserved names remain a list.

Option 1 removes the class. relay#201's properties then assert that the
fold finds twins and that every role-built row draws its owner, not that
a list is complete.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2 (2026-11-18, product)

Placed now at P1, option 1. It holds relay#156 and #217, which break E6 and the lookalike clause, and a third deny-list round would be the same defect again. Mock the PAGES panel and border look and show Kira before building, as she asks for relay-tui looks. relay#218 lands with it.

## Seen again

- 2026-11-20 (P4 First run in the app, decision 16): A role-built page could carry a title like 'relay · first run' in the main area. It cannot reach the first-run screen, which exists only before a hub does, but E6's wider question of marking relay-drawn screens everywhere is the settings phase's (P5). Kind: deferred.
