# P5b: a shell of its own for a role that edits files (relay#385 option 1)

Date: 2026-11-20. Closes relay#385 (option 1), and folds in relay#368,
relay#374, relay#359, relay#360, relay#358 and relay#376. Answers relay#372
and relay#366 with `relay house down <role>` and the README's memory advice.

## What changed

- A role with `:edit` has its own house: its own container, REPL, scratch
  directory and mounts. Mounts are the role's `:edit` folders plus the
  `:house` mounts marked `:trusted`. Other `:shell` roles keep the shared
  house.
- `relay.shell/house-of`, `houses`, `house-mounts`, `house-settings` and
  `place-mounts` are pure functions of the config and decide the assignment.
  Property tests cover them in `test/relay/houses_test.clj`.
- The sibling rule and the house-wide untrusted-mount rule are gone for
  `:edit` roles. Load refuses an untrusted `:house` mount that holds, sits
  inside, or is an `:edit` folder.
- The write-time scratch backstop stays in `relay.edits`. It reads the scratch
  labels of the acting role's own house.
- `relay house up|down|status [<role>]` act on the house a role works in.
  `build` and `remove` act on the shared image and every house.
- State lives in `data/shell/<house>/container.edn`, one lock per house. A
  house left behind by a role that lost `:edit` is removed by the tick.
- Write and undo report extended attributes and ACL entries that could not be
  set or restored (relay#358, relay#376). ACLs are reported, not restored.
- The setup example and README now describe the two-house case
  (relay#359). A steward with `:shell` that reads mail loads beside a Books
  role with `:shell` and `:edit` on a trusted Finance folder; a test covers
  that setup.

## Judgment calls

- One image serves every house of a data directory, since the image holds no
  data. Containers and state are per house.
- `:memory`, `:cpus` and the other `:house` settings apply to every house. No
  per-house override yet.
- Moves read every house's mounts, so a `:files` role cannot move a stranger's
  file into an `:edit` folder.
- No migration of old state: the old container is replaced on the next start,
  as the no-backward-compatibility rule allows.

## Open for Kira

- Whether an untrusted mount may sit beside an `:edit` folder in the same
  tree (refused at load for now). See the issue's decisions list.
- Whether a house needs its own memory setting.
