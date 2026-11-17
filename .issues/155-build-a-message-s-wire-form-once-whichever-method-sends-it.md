# Build a message's wire form once, whichever method sends it

## Context

Filed by triage's architect on 2026-11-17.

The abstraction at fault is that a message has two wire forms built by
separate code. A ready item is built in `relay.ready/wire-item`, and it
carries `replyTo` and, on each act, `offer`. A message in
`_relay/messages` is built through `relay.workspace/note-wire` and
`relay.channels/wire`, and it carries neither. A client building against
docs/client-protocol.md sees the same message in two shapes:

- relay#142: a message's numbered item has no `offer`.
- relay#143: a message has no `replyTo`.
- relay#144: a message item's `link` has no stated shape.

All three came from relay-macos-99 building Messages on 2026-11-17.
relay-macos is paused (decision 6), but relay-tui reads the same methods.

## Options

1. One builder. A message's fields (reply target, acts with `offer`,
   links) are built by one function that both `_relay/messages` and the
   ready view call. Each method then adds only what is its own. One test
   asserts that the shared fields of a message and its ready item are
   equal. This removes the drift, at the cost of a refactor of two
   builders and their tests.
2. Add the three fields to `channels/wire` and a test that compares them
   with the ready item's. This is cheaper, but the next field added to
   one builder can drift again.
3. Document the difference in docs/client-protocol.md and leave the code
   as it is. This costs nothing, and clients keep learning from refusals.

## Acceptance criteria

- [ ] An option is chosen, with the reason recorded here.
- [ ] A test fails when a message and its ready item disagree on a
  field they share.
- [ ] relay#142, #143 and #144 are closed by it.

## Plan

Related: relay#145.

## Log
