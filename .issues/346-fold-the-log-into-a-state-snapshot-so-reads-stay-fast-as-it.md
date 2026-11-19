# Fold the log into a state snapshot so reads stay fast as it grows

## Context

Every read and every command replays the whole log from the first event.
`relay.inbound/current-state` calls `core/replay` on `log/read-events`, and
`submit-quietly!` does the same inside `log/transact!` under the log's lock
(`src/relay/inbound.clj:30-46`). Ingested mail, calendar snapshots and
ingest dedup state all live in the log, so each command costs more as the
log grows, and the lock is held for longer. Kira raised this on 2026-11-19
alongside relay#345.

## Direction

The log stays the only record. The snapshot is a derived cache that can be
thrown away:

- It holds the folded state plus the seq of the last event it covers.
  Replay starts from the snapshot and folds only the events after that seq.
- It lives in the local state directory from relay#345, not in the synced
  folder.
- It is keyed by the fold's code version. A snapshot written by an older
  relay is ignored and rebuilt, because a change to `core/replay` can change
  what the same events fold to (old logs must still fold, I8).
- A missing, unreadable or mismatched snapshot falls back to a full replay.

## Acceptance criteria

- [ ] Property test: for any event log and any split point, folding the
      tail onto a snapshot of the head equals a full replay
- [ ] A snapshot from a different fold version, or a corrupt one, is
      ignored and rebuilt
- [ ] Commands under `transact!` fold from the snapshot, not from the
      first event
- [ ] The snapshot is written outside the synced data folder
- [ ] `docs/architecture.md` and `spec/relay.allium` describe the cache

## Open questions

- How to name the fold version: a hand-bumped constant, or a hash of the
  fold code. A hand-bumped constant is simpler, but it is easy to forget to
  bump it. A test that replays a fixed log against a stored state could
  catch the miss.
- Whether an in-memory snapshot in the long-running service is enough at
  first, with the on-disk one added later.

## Log

- 2026-11-19: filed from a conversation with Kira. Related to relay#345.

## Triage after P2g (2026-11-19, product)

Later (P3). The live log is 20K, so reads are not slow yet and Kira does
not feel this. It builds on relay#345's local state directory, so it comes
after that.
