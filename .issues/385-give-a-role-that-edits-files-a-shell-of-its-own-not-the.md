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

- [ ] 

## Plan

## Log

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
