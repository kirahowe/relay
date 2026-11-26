# Run a connection on a runner chosen in config, with Fly sprites as an opt-in runner

## Context

Kira, 2026-11-26, asked whether Fly's sprites (or another remote place
to run agents) would make CLIs safer to allow. She placed the answer in
the general-availability epic, relay#137.

What a sandbox fixes: a tool touching things on the Mac it should not
(it sees only what is mounted), and a tool sending data out (an egress
allowlist enforced from outside). What it does not fix: a tool acting
through a credential it holds. With `api.github.com` allowed and a
token that can write, the sandbox has no say. That part needs scoped
credentials (relay#115).

What sprites offer, from Fly's documentation on 2026-11-26:

- An egress policy (allowed domains) enforced outside the VM, by DNS
  and at the packet level, which code inside cannot change even as
  root.
- Checkpoints of the whole machine in about 300 ms, copy-on-write, that
  do not expire: undo for everything a run did.
- They run when the Mac is off, and for people without a Mac.

What counts against them:

- Egress is open until a policy is set. relay must set deny-all plus
  the connection's domains before anything runs, every time.
- They are off the Mac. Anything labelled private must not run there,
  and neither can anything that needs macOS (EventKit, the vault, local
  app databases).
- A paid account, which is Kira's call.

Sources: https://fly.io/sprites/,
https://fly.io/sprites/checkpoint-restore/,
https://fly.io/blog/running-untrusted-code/. Compare E2B, Modal,
Daytona and Cloudflare's sandboxes before choosing.

relay#485 already makes the runner a setting with one value, the local
container. This issue adds a second value.

## Acceptance criteria

- [ ] Kira has chosen a provider, or decided against a remote runner.
- [ ] A connection can name a remote runner only when nothing it brings
  in or receives is labelled private, and relay refuses the rest.
- [ ] relay sets a deny-all egress policy plus the connection's domains
  before the first command, and a test shows the run fails when the
  policy cannot be set.
- [ ] Scouts can run there as well.

## Plan

Part of relay#137. Needs Kira for the account.

## Log

- 2026-11-26: filed from the conversation in which Kira set decision 19.
