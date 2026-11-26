# Route relay-tui events through handlers on their types, denying by default

## Context

In `/setup`, pressing `a` did nothing. The reducer handled the new
`SetupToggleAll` event, but the hub routes each event through
hand-written type switches kept apart from the event types, and the
event was missing from them. `Surface.takes` accepts any event it doesn't
list, and `hubReducer.apply` ignores any event it doesn't list, so the
event was dropped with no error. The reducer's own tests called
`ReduceSetup` directly and never went through the routing. Kira asked
for the class to be removed: events should all flow through a single
handler, and tests should not be able to skip that path.

A read-only architecture review (2026-11-26) mapped the dispatch points
in relay-tui at `relay-tui.setup` (commit `d16ea346`):

- There are about 33 dispatch points in all: 15 type switches or lists
  on Event in core, 6 effect executors, 8 key-to-event tables in ui, and
  4 ui message switches. Seven are hand-kept lists of type names: `takes`
  (surface.go), the notice-clearing list and `apply` (hub.go),
  `fromOperator` (view.go), `authorityOf` (authority.go), `mapEffect`
  (hub.go) and the settings effect translation (settings.go).
- The defaults fail open. `takes` accepts an unlisted operator event on
  every surface. `authorityOf` gives an unlisted event `needsNothing`.
  `PaneKey.Hidden` and `ReadyKey.Hidden` are set in ui, and their zero
  value means "shown".
- Effects are dropped silently. `mapEffect` wraps every unlisted
  conversation effect in `ForSession`, and `sessionEffect` in ui runs
  only four of them. The settings translation in settings.go has no
  default.
- Hub state is changed outside `ReduceHub` (`DrawnHub`, `SetDraftText`,
  `RearmHub`, and direct writes to `ChatBeside` and `Notice` from ui).

Tests that skip the production path:

- The `Single` harness (single_harness_test.go) reimplements the router,
  with its own surface function, a test-only `PaneToggle` and a test-only
  `Connected`. It has 75 call sites. board_test.go has 56 of them and
  never calls `ReduceHub`.
- `ReduceSetup` is called directly 43 times, and `Reduce` 26 times.
  `ReduceApp` is exported only for tests.
- The hub tests' `apply` helper sends operator events without the
  `KeyPressed` that ui always sends first.
- `genOperator`, the surface property tests' generator, never generates
  a setup event, `ShowThinking` or `ItemScroll`.
- The ui tests go through `Model.Update` against the fake hub and are
  sound.

Defects already fixed in relay#474's workspace:

- `SetupToggleAll` routed (`d16ea346`, with the `SetupKey` mark).
- A settings answer needs a live key, ArmDelay after its own screen
  arrived (`ca0bbc1a`). Before this, a double Enter applied a review
  the operator never saw.
- `fromOperator` counts every setup key (`ca0bbc1a`).

Other seam problems the review ranked, for the architect:

1. Authority inputs (`Hidden`, `Card.Shown`, the scroll `Max` and `Page`)
   are computed in ui and trusted by core.
2. The draft exists twice, in the textarea and in `core.Drafts`.
3. Where the keys are is spread over several booleans, and `apply`
   re-checks them after `takes` has filtered.
4. ui makes decisions that belong in core: Enter starting a conversation,
   what Ctrl-C does, and the connecting and holding state machine.
5. Layout flows from render into core through `ChatBeside`.

## Acceptance criteria

- [ ] Every Event type declares its hub handling as a method, so a new
      event without one does not compile. `hubReducer.apply`, `takes`,
      `fromOperator`, `authorityOf` and the notice list are gone.
- [ ] An operator event declares the surfaces that take it. An empty set
      takes nothing.
- [ ] Every Effect type declares how the shell runs it, through a port
      that ui implements. The ui effect switches and `mapEffect` are
      gone, and no effect can be dropped silently.
- [ ] Flags that grant authority deny at their zero value.
- [ ] Core tests enter only through the front door (`ReduceHub`, or one
      client reducer), and send `KeyPressed` before each operator event
      as ui does. The `Single` harness and `ReduceApp` are gone.
- [ ] A test lists every Event and Effect type with go/types and checks
      that each operator event has a non-empty surface set and is made
      somewhere in ui.
- [ ] A ui property test checks that every key in each surface's keymap
      makes an event that surface takes, through `Model.Update`.
- [ ] `make check` passes at every step.

## Plan

Land in steps, with tests passing at each one:

1. Add an `Operator` interface with `surfaces()` and `authority()` on
   the operator events. Replace `takes`, `fromOperator`, `authorityOf`
   and the notice list with it.
2. Give `Effect` a `run(Shell)` method, and give conversation effects a
   `lift(Conv)` method in place of `ForSession` and `mapEffect`. Delete
   the ui executors.
3. Add `onHub` to `Event`, moving the `apply` cases over one group at a
   time until `apply` is gone.
4. Split the events only a conversation takes into their own interface,
   retype `Routed` to carry one, and delete `reducer.apply`.
5. Port the board, pane and conversation tests to a hub-backed helper,
   then delete the `Single` harness, `ReduceApp` and the exported
   `Reduce`. Move core tests to `package core_test`.
6. Optionally, add one client reducer over connecting, first run and
   the hub, so ui has a single entry point.

The review rejected a `map[reflect.Type]handler` registry, which is
checked at run time, and generated switches, which keep the switches.
It estimates 1,500 to 2,000 lines touched, most of it moved code.

## Log

- 2026-11-26: Filed from the architecture review after `a` failed in
  `/setup` (relay#474).
