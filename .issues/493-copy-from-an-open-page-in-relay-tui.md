# Copy from an open page in relay-tui

## Context

relay-tui's `y` and `Y` copy from the conversation (rpqxtsom,
2026-11-26). On a page they mean yes to a question (archive a card, keep
a link), so nothing on a page copies yet. A card's text can be just as
hard to get out of the terminal as a reply.

The drag selection in relay#491 may cover this on its own, if it works
over a page as well as the conversation. Decide after #491 whether pages
need a key of their own, and which one, since y is taken there.

## Acceptance criteria

- [ ] Text on an open page can be copied, by drag or by a key that does
  not clash with yes.

## Plan

## Log
