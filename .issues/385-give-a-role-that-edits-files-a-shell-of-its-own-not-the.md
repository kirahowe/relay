# Give a role that edits files a shell of its own, not the house's shared one

## Context

Filed by triage's architect on 2026-11-19, from the inbox after P5a
(decision 14). P5a is committed in workspace p5a and has not landed.

The abstraction at fault is relay.shell's house: one container, one REPL,
one `/scratch` and one set of mounts per data directory, shared by every
role with `:shell`. Decision 14 says a role with `:edit` never reads
outside text, so its sessions are never contaminated and a write needs no
extra rule. With a shared house that premise holds only if no other role
in the house ever reads outside text either. P5a therefore made the trust
unit the whole house, not the role:

- `relay.edit/sibling-problem` refuses `:edit` when any other `:shell`
  role can read outside text.
- One untrusted mount refuses `:edit` for every role.
- `relay.edits/write-file!` refuses every write while the shared scratch
  labels name outside text, until `relay house down`. To read them it
  reaches into relay.shell through `scratch-labels-now`.

Symptoms:

- relay#368: one role that reads a stranger's mail and runs a shell
  command stops every `file_write` until the shell restarts.
- relay#374: one untrusted mount, such as Downloads, blocks `:edit`
  house-wide.
- relay#359: the sibling rule is hard to state in relay.example.edn,
  whose own `:house` example mounts an untrusted Downloads folder. A
  setup that follows the comments is refused at load.

Related, not blocked: relay#351 (the `scratch-labels-now` wrapper exists
because edits reads the shared scratch), relay#360 (the end-to-end
scratch backstop test), relay#372 (restarting a runaway REPL means
restarting every shell role's container), relay#366 (one `:memory` value
for the REPL and every other shell user).

Kira's own setup is the case that matters: per relay#359 and #370, a
steward with `:shell` that reads mail cannot share a house with a books
role holding `:edit`.

## Options

1. A house per `:edit` role. Each role that holds `:edit` gets its own
   container, REPL, scratch directory and mounts (only its `:edit`
   folders and trusted mounts). The other shell roles keep the shared
   house. The sibling rule and the house-wide mount rule go away. The
   scratch backstop stays as a second check, but it can only be tripped
   by the role's own sessions, which decision 14 already keeps clean.
   This removes the class. Cost: relay.shell names, state, up/down and
   image reuse per house rather than per data directory; a second JVM
   with noj (about 2G, relay#366); `relay house down` takes a role;
   README, spec and tests for two houses.
2. One container, separate scratch directories and mounts per role. It
   costs less, but the REPL and the container's processes are still
   shared. A command from a contaminated role can read or write another
   role's scratch unless relay also separates users inside the
   container. That is a weaker boundary than option 1, and relay would
   have to argue it holds.
3. Keep the house-wide rule. Fix the comment (relay#359) and the
   refusal texts, and answer relay#368 and #374 with "keep it". Nothing
   to build, but a role that reads mail with a shell and a role that
   edits files cannot coexist, and that rules out Kira's setup.

## Acceptance criteria

- [x] A role with :edit has its own container, REPL, scratch directory and mounts (its :edit folders and the trusted mounts). Other :shell roles keep the shared house.
- [x] The sibling rule and the house-wide untrusted-mount rule are gone for :edit roles. The write-time scratch backstop stays and reads the role's own house.
- [x] relay.shell names, state, up/down and status are per house; `relay house up|down|status` take a role.
- [x] A steward with :shell that reads mail loads beside a Books role with :shell and :edit on a trusted Finance folder (relay.houses-test).
- [x] The house assignment is a pure function of config with property tests.
- [x] README, resources/AGENTS.md, setup/relay.example.edn (relay#359) and spec/relay.allium say it.

## Plan

Option 1, as Kira chose.

## Log

### Built (P5b, 2026-11-19)

What a house is. `relay.shell/house-of config role` is "shared" for a role with :shell and no :edit, and "edit:<role>" for a role with :edit. `houses`, `house-mounts`, `house-settings` and `place-mounts` are pure and are the only place the assignment is decided. The tools, the write tool, the tick and the CLI all go through them.

Judgment calls, with the reason:

- **The edit house mounts its :edit folders itself.** Its mounts are its own :edit folders (always trusted) plus the :house mounts marked :trusted. A folder already inside a trusted mount is not mounted twice. So Kira lists Finance under :edit and nowhere else. Listing it as a trusted :house mount still works and also shows it to the shared shell.
- **One image for every house.** The image holds no data and building it needs the network, so houses of one data directory share it. Containers, labels and state directories are per house. The shared house keeps its old container name; an edit house adds a hash of its key (`relay-shell-<h>-<role hash>`). So `relay house build` builds once and restarts every house that was running; `remove` takes all houses and the image.
- **State moved to `data/shell/<house>/container.edn`** (shared, or edit-<hash>), each with its own lock, so scratch labels are per house. No migration, per "no backward compat yet": the old container is replaced on the next start.
- **Operator-facing shape.** `relay house up|down|status [<role>]`: with a role, the house that role works in (an :edit role's own, otherwise the shared one); with none, every house. `build` and `remove` take no role because they act on the shared image, and say so. Output names houses "the shell of books" and "the shared shell", or plain "the shell" when there is only one house, so a setup without :edit reads as before. The tick starts each house separately, so one that will not start (a missing Finance folder) stops no other.
- **Stale houses are removed.** A role that loses :edit leaves a ~2G container running forever otherwise. Each house records its container name and runner in its state file; the tick (and `relay house remove`) removes the containers of state directories no current house matches.
- **An untrusted :house mount that is, holds or sits inside an :edit folder is refused at load** (conservative). :edit says the folder holds only Kira's own files and the mount says it may not. Textual comparison of paths, as relay.files does. If Kira keeps an untrusted Documents mount and edits Documents/Finance, she must mount the two apart. Asked in decisions_needed.
- **The move checks see every house's mounts.** `relay.files` refuses moves into a trusted folder from outside it. An :edit folder is now trusted without being a :house mount, so moves read `place-mounts` (the :house mounts plus every :edit folder as trusted). Without this, a :files role could have moved a stranger's file into Finance.
- **`:memory`, `:cpus` and the rest of :house apply to every house.** One value serves all (relay#366). The README advises 2G for the house with the REPL. No per-house override yet.
- **The backstop stays**, in relay.edits (and the log's rule): it reads the scratch labels of the acting role's own house. The end-to-end test (relay#360) runs a contaminated session of Books' own through sh and the REPL on the stand-in runner and then file_write, with no stub, and shows the refusal and that `relay house down books` clears it.

relay#358 and relay#376. `set-xattrs!` returns the names it could not set (not the system's own, com.apple.provenance). `replace-file!` returns them with the ACL entries of the file it replaced. A write says so in its result, saves it in `edits/<n>/notes` for `relay edits`, and undo says it again with the original's ACL (kept as text beside the original, `original.acl`, only to be reported). A `.xattrs` file that exists but cannot be read stops the undo before anything changes. ACLs are reported, not restored, as Kira said.

Folded in: relay#368, relay#374, relay#359, relay#360, relay#358, relay#376. relay#351 (`scratch-labels-now`) stays as the one name edits uses, now on the role's own house. relay#372 and relay#366 are answered by `relay house down <role>` and the README's memory advice.

## Triage after P5a (2026-11-19, product)

Now (P1), option 1 (a house per :edit role). Kira's own setup, a steward with :shell that reads mail beside a books role with :edit, is refused at load, so P5a cannot reach her hands for the finance goal at all. Option 3 rules her setup out for good and option 2 leaves a shared REPL that relay would have to argue is a boundary. Option 1 keeps decision 14 as written. It is security work, so it needs the full loop and the adversarial review, and its fix must keep 'no session that can run in an :edit role's shell can hold outside text'. Kira is asked to confirm the second ~2G JVM before it is built.

## Kira, 2026-11-19

Separate role, own shell: the finance role (say Books) gets its own shell container and REPL; about 2 GB while it runs is fine. Dispatch option 1.

## Orchestrator, 2026-11-20: P5b's open calls

- An untrusted :house mount that is, holds or sits inside an :edit folder is refused at load. Kept: :edit means the folder holds only Kira's own files, and the conservative side keeps a stranger's file from reaching the editing role as her words. Easy to relax later; hard to take back writes made under it.
- One :house :memory and :cpus for every house, for now. A per-house value waits until real use shows the steward's house should be smaller (relay#366).
- ACLs are reported, not restored (Kira, relay#376).
- The tick no longer starts a shared container when no role holds :shell. Kept: cheaper, and nothing used it.

## Kira, 2026-11-20

Require explicit trust: relay refuses :edit on a folder unless it is, or is inside, a :house mount marked :trusted. Granting :edit no longer implies trust (from P5b's adversarial review, finding 2).
