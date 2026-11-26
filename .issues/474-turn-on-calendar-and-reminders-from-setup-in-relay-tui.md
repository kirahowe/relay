# Turn on calendar and reminders from /setup in relay-tui

P5c, the first slice of decision 17 in docs/plans/app.md.

## Acceptance criteria

- [ ] `/setup` in relay-tui's composer, and a Settings line at the foot of
      the sidebar, open relay's own settings screen.
- [ ] Kira turns calendar and reminders on for a role, choosing the
      calendars and lists, sees the exact change to relay.edn, and applies
      it with a press. It takes effect without a restart or a terminal.
- [ ] She can turn it off the same way.
- [ ] No tool, card op, page press or surface function can reach the
      settings methods.
- [ ] relay.edn keeps its comments and every other setting.
- [ ] relay-tui has a slash-command registry that the next command joins
      with one entry.

## Plan

relay: a pure `relay.settings` flow and a rewrite-clj edit of relay.edn,
with a shell for EventKit and the write. `_relay/settings` and
`_relay/settings/answer` reuse first run's screen shape, plus a "multi"
question. serve reads config through an accessor that reloads.

relay-tui: a pure slash-command registry in core, `/setup`, and the
settings overlay sharing first run's screen reducer.

## Log

- 2026-11-26: Started. Two agents build the halves in ../relay.setup and
  ../relay-tui.setup against one wire contract.
