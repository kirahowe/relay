# Make core's boxes follow decision 12: no Chat box on a role's conversation

## Context

Filed by triage's architect on 2026-11-19, after P2f (frames and the
chat, decision 12).

The abstraction at fault is relay-tui's box grid in
`internal/core/focus.go`: `Boxes = [Roles, Pages, Main, Chat]`, the same
four boxes whatever is open. Decision 12 says a role's conversation has
no separate Chat box: the input is the last thing in the conversation.
P2f's brief kept it render-only, so `panels` draws Main and Chat as one
panel on a conversation and `boxName` calls both "Conversation", while
core still moves the keys between two boxes and still describes the old
layout in its words. The keys and the screen now disagree about what a
box is.

Symptoms:

- relay#336: on a role's conversation, Up and Down move the keys between
  Main and Chat with nothing on screen changing but the hints. It is
  filed as a question for Kira, but decision 12 already answers it: there
  is no separate Chat box there.
- relay#330: the mapping of two core boxes to one panel lives only in
  render and the P2f log.
- relay#333: `focus.go`'s comment still says "Chat is the input under
  it".
- relay#332: core's help row for `i` still says "type in the chat box".

Related, not blocked: relay#247 (moving between boxes reversible by
position), relay#215 (one open view and one cursor per sidebar panel),
relay#263 (E7).

## Options

1. Core's layout follows decision 12. On a role's conversation there is
   one box, whose items are the messages and then the input: j/k and the
   arrows move through them, Enter or `i` on the input starts typing, and
   Esc steps out. BoxChat exists only under a page. The help rows, the
   comments, the keymap and README agreement tests and the focus
   properties (arrows work in every state, every box reachable without
   Tab, Esc only goes back) change with it, and render drops its
   two-to-one mapping. Cost: a core change with its property tests and
   goldens. It removes the class: render no longer has to reinterpret
   core's boxes.
2. Keep two core boxes and make the difference visible: the input row is
   marked when Chat has the keys, and the help rows are reworded to fit
   both. Cost: render and help text only. The screen and core still
   describe different layouts, so every later key change has to remember
   the mapping.
3. Leave it as P2f built it and fix the comment and help row. Cheapest.
   The invisible Up and Down stays.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage (2026-11-19, after P2f)

Placed now (P1), option 1. The build contradicts locked decision 12 (a role's conversation has no separate Chat box), and the invisible Up/Down between Main and Chat is an E7 papercut. relay#336 needs no question to Kira: decision 12 answers it. Options 2 and 3 keep core and the screen describing different layouts. Dispatch before relay#343, since both touch panels.
