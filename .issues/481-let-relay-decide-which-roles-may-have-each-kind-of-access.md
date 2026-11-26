# Let relay decide which roles may have each kind of access

## Context

Decision 18 (Kira, 2026-11-26): a person turns on a source or a use in
`/setup`, and relay decides which roles get it, from labels and the split
by task. Trying the /setup slice (relay#474), Kira could not tell which
role to give her calendar and reminders, and should not have to: the
safety is meant to be relay's, not hers. For now P5c gives them to the
main role only.

## Acceptance criteria

- [ ] relay works out, from labels and grants, every role that may safely
      have a kind of access, and gives each what it needs (for example
      read-only calendar for a helper that is not public and holds no
      `:edit`), with no question to the person.
- [ ] Where the safe answer is a role of its own (an `:edit` folder for
      finances), turning it on in /setup sets that role up instead of
      asking for one.
- [ ] The rule holds for every later /setup item (P5d, P5e).

## Plan

## Log
