# Give each part of relay-tui's conversation panel its room before drawing, not by cutting what it drew

## Context

Filed by triage's architect on 2026-11-19, after P2f (frames and the
chat, decision 12).

The abstraction at fault is how relay-tui's renderer sizes the
conversation panel and the chat under a page. Nothing decides up front
which parts must stay whole and how much room each gets. Each part is
drawn as finished strings, and then whatever does not fit is cut, in
several places that do not know about each other:

- `framed2` in `internal/render/frame.go` truncates the top border's
  right side to `width - StringWidth(top) - 6`, after the title has
  taken what it wants. P2f put the embedded-chat note there, beside the
  turn count and "N more", so a long role title eats the note.
- `hubConv` in `internal/render/hub.go` (about 220 lines) builds the
  bottom rows, trims a tall draft, trims notes for the pane's question,
  then works out `room` by subtraction. When the detail view is open it
  replaces `rightParts` outright, which drops the note.
- `panels` then sizes the chat box under a page as
  `min(len(bottom)+2, mid-2)` and gives the page whatever is left, which
  can be its two border rows and no content.
- `miniReply` takes the last `miniLines` drawn lines with no notion of
  which are text, so a blank paragraph break uses one of them.
- The status strings are built with a two-space lead and `trimLead`
  strips it again around SGR codes.

relay#325 is the same pattern for buttons in a Row: `row()` cuts a
child's line after its span was recorded. That issue is already placed
and covers the button case only.

Symptoms:

- relay#331: the embedded-chat note is cut or vanishes when the role
  title is long, and is dropped while an item's detail is open.
- relay#338: the question of where the note goes when the top border is
  full. With a reserved width it never has to move.
- relay#335: a long queue of queued messages under a page squeezes the
  page to zero content rows.
- relay#328: `hubConv` mixes status building, bottom assembly, draft
  trimming and pane sizing.
- relay#329: `trimLead` exists only to undo a lead the status strings
  should not have.

Related, not blocked: relay#334 (a blank row takes one of the reply
lines under a page, a selection question inside the chat's rows),
relay#325, relay#183 (the note's wording), relay#146 (the 80x24 least
size), relay#208 (tracker headers truncating labels).

## Options

1. A small pure layout step before drawing. It takes the panel's width
   and height and a list of parts, each with what it must keep whole and
   what it may give up, in order: the note before the title, the title
   before the turn count and "N more"; at least one page content row
   before queued messages; the input row before notes. It returns each
   part's room, and the drawing code draws into that room and never
   truncates after the fact. Status selection becomes its own pure
   function, the lead spaces and `trimLead` go, and the detail view adds
   its tag instead of replacing the right side. A property over widths,
   heights, title lengths, queue lengths and draft sizes checks that the
   note is always whole when present and the page always keeps a row.
   Cost: a rewrite of `hubConv`'s sizing and of `framed2`'s right side,
   with golden updates. It removes the class for this panel and fits
   relay#325's option 1.
2. Keep the current flow and add priorities where they broke: cap the
   title by the note's width in `framed2`, append in the detail case,
   cap the chat box so the page keeps a row. Cost: three local fixes and
   their tests. The next part added to a border or the bottom rows needs
   its own fix again.
3. Fix relay#331 and relay#335 as filed and leave relay#328 and #329 as
   cleanups. Cheapest, and it keeps the class.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage (2026-11-19, after P2f)

Placed now (P1), option 1. Its symptoms sit inside P2f's own scope and Kira would hit them trying the phase (decision 7): the embedded-chat note P2f moved into the top border is cut by a long title and vanishes with the detail view open (relay#331), and a long queue leaves the page with no rows, against decision 12's 'the page above never jumps' (relay#335). Options 2 and 3 keep the class, and relay#325 is the same cut-after-drawing pattern. The layout step should also carry relay#337's padding rows as a part that gives way first, and fix relay#334's blank row in the reply lines.
