# Pair relay with its relay-tui by an explicit path and a protocol version, not the sibling named relay-tui

## Context

Filed by triage's architect on 2026-11-20, after P4.

The decision at fault is how relay and relay-tui find each other. Each one
finds the other by a fixed sibling name. `relay.setup/relay-tui-bin` takes
`../relay-tui/bin/relay-tui` beside relay's checkout, and relay-tui's
end-to-end tests default to `../../../relay` (the `-relay` flag in
`internal/ui/relay_e2e_test.go`). They skip when it isn't there. Phase
workspaces are named `relay.pN` and `relay-tui.pN`, so from a workspace
both names land on the main checkouts, which don't have the phase's change.
Nothing in the handshake says which version of the protocol each side
speaks, so a mismatch shows up as an unrelated error, or as a test that
silently skips.

Symptoms:

- relay#447: bare `relay` from relay.p4 runs main's old relay-tui, which
  dies on `handshake: {"code":-32601,...}`. Any relay and relay-tui skew
  after an upgrade gives the same cryptic error.
- relay#448: relay-tui's first-run e2e cases are skipped in the workspace
  gate because `-relay` points at main, and "All passed" doesn't cover them.
- relay#450: a real pty walk of bare `relay` into the new relay-tui can't
  be done before landing, for the same reason.
- relay#191: `bb verify`'s catalog step compares relay.p3's catalog with
  `../relay-tui`'s copy, which is main's, not the phase's.

## Options

1. Pair explicitly and check the version. A workspace pair records its
   partner in a file (written by `bb ws-new` or factory.edn, not an
   environment variable). relay's launcher, `bb verify` and relay-tui's
   e2e tests read it, and when verify asks for a partner the e2e cases
   fail instead of skipping. The `initialize` exchange carries a relay
   protocol version, and relay answers an older client with a plain
   "update relay-tui" line. This removes the class for workspaces and for
   upgrades. Cost: the pairing file and three readers, a version field on
   both sides, and a test for each mismatch.
2. Fail loud, keep the sibling names. The e2e skip becomes a failure under
   verify, verify passes `-relay <root>` itself, and the version check is
   added. Workspace runs still pair with main unless someone passes the
   paths by hand.
3. Keep it. Land both repos together and rebuild, as #447 suggests. Each
   phase that touches both repos keeps filing these.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P4 (2026-11-20, product)

Now (P1). relay#448 breaks a guarantee and is held on this issue: the gate reports All passed while the first-run e2e cases skip. Take option 1. It also turns #447's cryptic -32601 into an 'update relay-tui' line, which Kira would otherwise meet after an upgrade, and stops every two-repo phase filing the same issues. Option 2 still pairs workspace runs with main.
