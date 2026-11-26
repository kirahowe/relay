# Storage layout: sync only the record, keep the rest local with retention

## Context

Kira's worry: a cloud sync folder fills up without any warning. Once it is
full, sync stops, and she would not know relay's data was no longer backed
up. relay never deletes anything from its data directory, so every wake
adds to what gets synced.

On 2026-11-19 the live data directory was 288K: `runs/` 248K, `log/` 20K,
plus config. That is no problem yet. The layout still mixes three kinds of
file in the one synced folder:

- The record. `log/YYYY-MM.jsonl` and config (`relay.edn`, `webtool.json`,
  `connections/`). This is the only source of truth
  (`docs/architecture.md:258-280`).
- This Mac's working state. `.last-tick`, written every five minutes
  (`src/relay/cli.clj:788`) and shown by the sync client (Sync.com) as a change each time.
  Also the `*.lock` files and `shell/container.edn`. None of these should
  sync, and syncing lock files is a hazard of its own.
- History and caches that grow with every wake and are never pruned:
  - `runs/<role>/<wakeId>/`: transcripts, `shown/`, `read/`, `work/`
  - `runs/<role>/sessions/` and the `conversations-*` directories
  - `webtool/snapshots/`

Outside the data directory, the brew service log and ntfy's cache file also
grow without rotation. They use local disk, not cloud storage.

Some of `runs/` is still read: `relay week` and `relay traces` read
transcripts and sessions, resuming a session needs its session log, and the
egress URL check needs `shown/` while a session can still be resumed.
Conversations that have ended are never reopened (`README.md:1984-1991`).

This also serves the public-agent direction. Setup asks the user to pick one
folder in whatever cloud they use. relay keeps a small record there and
everything else on the Mac.

## Decisions

- 2026-11-19, Kira: agrees with this model. Setup asks the user to pick a
  cloud folder for the record.
- 2026-11-24, Kira: `runs/` stays local, does not sync, and is kept for
  60 days. That window covers `relay week` and flagging a bad wake after
  the fact.
- 2026-11-26, Kira: setup refuses an iCloud Drive folder for the record for
  now, with a note that says why. iCloud can evict files to free space, and
  an evicted log segment cannot be read, so the record would break. Moving
  the hot files out does not fix that. Allowing iCloud later is easy;
  taking it back from people already on it is not.

## Open questions

- relay cannot see a cloud provider's quota without provider-specific
  knowledge (see the no-reverse-engineering rule). What it can do is report
  the record's size and growth and the local disk's free space, and warn
  past a threshold.
- Separate from storage: state is a full replay of the log on every read
  (`src/relay/inbound.clj:33,44`), so reads slow down as the log grows. This
  may want a fold snapshot later. File it separately if triage agrees.

## Acceptance criteria

- [ ] The data directory a user syncs holds only `log/` and config
- [ ] `.last-tick`, lock files and container state live in a local state
      directory outside the synced folder
- [ ] `runs/` and `webtool/snapshots/` live locally and are pruned past a
      retention window, never touching a resumable session or anything
      `relay week` still reads
- [ ] The service log and ntfy cache are rotated or capped
- [ ] `relay status` shows the record's size and local disk headroom, and
      warns past a threshold
- [ ] Setup asks for the cloud folder that holds the record
- [ ] Setup refuses an iCloud Drive folder and tells the user why
- [ ] README, `docs/architecture.md` and `spec/relay.allium` describe the
      layout

## Plan

## Log

- 2026-11-19: filed from a conversation with Kira about cloud storage. The
  data-directory map came from reading the code, not her live data.

## Triage after P2g (2026-11-19, product)

Now (P1). The architect names the no-data-loss guarantee as one the fix
must keep: a full cloud folder stops sync with no warning, and synced lock
files are a hazard. It moves files under `~/Sync/relay`, which needs Kira,
and the 60-day retention for `runs/` is still unconfirmed. Questions for
Kira are in docs/plans/log/2026-11-19-triage-P2g.md. Retention pruning must
never touch `log/`, config, or anything still resumable or read by
`relay week`.

## Triage after P5a (2026-11-19, product)

P5a adds a constraint: undo originals live under the data directory's edits/<n>/. Retention pruning or moving files out of ~/Sync/relay must never prune or strand edits/, or relay undo loses the original of Kira's files.

## Seen again

- 2026-11-19 (from phase P2i Threads, stumble): I saw no way to delete or reap old conversations and no age or limit shown, which the user asked for.
