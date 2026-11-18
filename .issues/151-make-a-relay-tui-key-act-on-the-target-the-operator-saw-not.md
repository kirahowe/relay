# Make a relay-tui key act on the target the operator saw, not a cursor position

## Context

Filed by triage's architect on 2026-11-17, at the start of the
docs/plans/app.md initiative.

The abstraction at fault is relay-tui's board cursor. An open card's
selection is a line number (`core.Cursor{Entry, Line}`). The saved view
keeps that number, and a key that acts resolves it against the board as
it is when the key is handled. Nothing records which item the operator
saw under the cursor. Each place where the board changes under the cursor
therefore guesses again at what the operator meant:

- relay#109: a later `CardsChanged` removes the selected line, `reanchor`
  moves the cursor to its neighbour, the "gone" notice is held back by an
  older failure, and x ticks the neighbour.
- relay#131: keys held while connecting are replayed onto a card the
  saved view restores. j and x tick a box that was never on screen, since
  `authorityOf` holds back only archive-yes and end-yes.
- relay#132: after a restart the saved view puts the cursor back by line
  number, so a role's insert above moves it onto another item, with no
  notice.
- relay#146's second criterion (no key acts below the least size, while
  connecting, or while keys are held) is the same rule for a frame too
  small to show anything.

The class keeps coming back. relay#110's review ran six rounds on where
a visibility check and the final screen disagreed, and relay#100's
rounds three and four found relay#109, #131 and #132. relay#141 covers
half of it: a key acts only on a target the last frame drew. It does not
cover a target that is drawn but is not the one the operator chose,
which is what relay#109 and #132 do.

## Options

1. A key carries the identity it was pressed on. The frame lists the
   targets it drew by stable id (an item's or row's id, a surface
   input's path with the card's rev), as relay#141 proposes. A key that
   acts names the target under the cursor in the frame on screen when it
   was pressed. The core acts only when that id is still live and in the
   last frame. Otherwise it does nothing and puts the cursor on the
   card's title with a note. The saved view keeps the id, not the line.
   A replayed key has no frame of its own, so it can move but never act.
   This removes the class, and it means relay#141's work plus ids
   in the cursor and the saved view. It costs a change to every acting
   key and a property test over keys, sizes and board changes.
2. Open on the title whenever the target is in doubt. When the selected
   line has gone, after a restart, and after a replay, the cursor goes to
   the title, as relay#100 already does for surfaces. This is cheap, and
   it fixes the three symptoms. But each new place the board can change
   under the cursor needs the same rule again.
3. Fix each symptom as filed. This is cheapest now, but the class stays,
   and the next widget (relay#107's TextField and ChoicePicker, a page in
   P1) brings its own cases.

## Acceptance criteria

- [ ] An option is chosen, with the reason recorded here.
- [ ] No acting key in relay-tui resolves its target from a line number at
  the time it is handled.
- [ ] relay#109, #131 and #132 are closed by it, each with its own
  regression test.

## Plan

Related: relay#141, relay#110, relay#100, relay#146.

## Log

## Seen again

- 2026-11-17, phase P1 (kind: deferred): Per-line key targeting inside an open card is still by line number (relay#151 is unchanged); only page selection is by id.


- 2026-11-18, phase P2 (kind: deferred): relay#151 is only partly done: form ops name their target by path and rev, but a key still resolves its line from the cursor position in the open card.

- 2026-11-18, triage after P2c (architect): relay#286 and #289 are this
  cause. P2c faced the choice between two rules for where the cursor goes
  after a role changes a card: send it to the title on any change
  (strict), or keep it when everything down to the focused line is
  unchanged (relaxed). A cursor held as a position forces that choice.
  With option 1 the cursor holds the focused item's id, so it stays on
  that item whatever a role adds around it, and goes to the title only
  when the item is gone. Both are blocked on this issue.
