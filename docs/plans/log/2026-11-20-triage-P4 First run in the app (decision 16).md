# 2026-11-20 triage after P4, first run in the app (decision 16)

This is triage over the inbox after P4. P4 is in workspaces relay.p4 and
relay-tui.p4 and has not landed. The architect ran first. This entry
records product's placements. The plan is docs/plans/app.md.

## The architect's shared causes

- relay#471 (new). relay.shell's per-house `container.edn` is the only
  record of two things: that a house's container exists, and what labels
  its /scratch holds. Nothing ties the file's lifetime to the container's.
  `down!` and `retire-stale!` delete the state even when the runner's `rm`
  fails. `read-scratch!` reads the container by name without checking the
  state, so missing state reads as scratch labels `[]`, which means clean.
  `retire-stale!` finds containers only by walking state directories, so
  the old shared `relay-shell-<h>`, which has no state, is never removed.
  Symptoms: relay#434, #435. Options: (1) the runner says what exists, and
  relay reconciles with it, deletes state only after a confirmed removal
  and reads missing state as unknown; (2) patch the two paths; (3) fail
  closed only.
- relay#472 (new). relay and relay-tui find each other by a fixed sibling
  name, and the handshake carries no protocol version. Workspaces are
  relay.pN and relay-tui.pN, so both names land on the main checkouts, and
  a skew shows up as a cryptic -32601 or a silent skip. Symptoms:
  relay#447, #448, #450, #191. Options: (1) pair explicitly through a file
  and check a protocol version; (2) fail loud and keep the sibling names;
  (3) keep it.
- relay#433 (existing, no new issue). factory's phase loop never tells the
  implementer which stages it runs itself, so P4 filed them again: the
  plan log and issue files (relay#452) and the full gate (#455). The
  options are as recorded in #433.

## Guarantees the architect named

- relay#434: decision 14 and the threat model. One plausible runner
  failure during `relay house down` deletes the state while the container
  lives on. A fresh `:edit` session's `file_write` then reads the
  contaminated /scratch file with labels `[]` and writes it into Kira's
  folder, after the operator was told the scratch was gone. Placed now
  through #471.
- relay#448: relay's AGENTS.md says `bb verify` runs every check and a
  failing test is fixed, not skipped. relay-tui's first-run e2e cases skip
  in a workspace gate, so "All passed" does not cover the P4 change it
  reports on. Placed now through #472.

## Placements

### Now (ready, P1)

- relay#471, option 1: it carries #434's guarantee. A lost state file
  must never clear a label, and a forgotten container must still be found.
  The fail-closed read lands first, because it alone closes #434's hole.
  The runner listing and reconciliation follow and close #435.
- relay#472, option 1: it carries #448's guarantee. It also turns #447's
  -32601 into an "update relay-tui" line, which Kira would otherwise meet
  after an upgrade, and it stops each two-repo phase filing these issues
  again. Option 2 still pairs workspace runs with main.
- relay#434 and relay#448: raised to P1. Each stays held on its
  structural issue, which is placed now with this fix as its first step.
- relay#466: E4. If bare `relay` ends after "relay is ready" and drops a
  newcomer at the shell, the journey breaks at its last step. Check it in
  the real flow first, since the walk relaunched from a command list. If
  only the stand-in does it, close it with that note.

### Later (ready, P2)

- relay#437: only a failed setup hits it, but a newcomer is then left
  with a half setup that relay refuses to redo. Write relay.edn last.
- relay#440: on a busy API, Enter after the retry line sends an empty
  key. A copy change is enough.
- relay#441: someone who answers no is never told chats end when
  relay-tui closes. With #469 and #449.
- relay#442: the old red error stays while a new key is pasted.
- relay#446: only when the harness cannot start, which a brew install
  should not hit. A crashed zero-turn wake also hides the welcome for good.
- relay#449: decision 16's "offered again in settings". P5's screens.
- relay#454: the tap's caveats are the first text a newcomer reads after
  `brew install`. If they still name `relay init` or a shell command for
  the key, E4 misses.
- relay#467: #442 says dots show while a key is typed, so check a paste
  before changing anything.
- relay#468: the folder step should say the folder is created, that a
  non-empty one is refused, and what `~` means.
- relay#469: the no path should say the choice can change later, once
  P5's settings can keep that promise.
- relay#470: give the refused-key line a next step.

The key-screen items (#440, #442, #467, #470) go well as one batch.

### Later (ready, P3)

- relay#438: an unused require. With #439.
- relay#439: code placement in cli.clj and relay.setup. Kira never sees it.
- relay#443: the welcome's copy is a placeholder Kira will refine
  (decision 16). Do the list layout then.
- relay#444: a comment in relay.edn, a file E4 says a newcomer need not
  open.
- relay#445: only a hand-edited, broken config.edn reaches it.
- relay#451: a test teardown flake, seen once.
- relay#453: relay's converse tests cover the blocked cases. The e2e adds
  little until #472 runs it against the phase's relay.
- relay#456: write it after Kira answers #464 and #465.

### Dropped

- relay#436: a duplicate of #437.
- relay#457, decided by product: no push channel on first run. Decision 16
  offers features later, when a use case needs them, and the house model
  asks for fewer interruptions. A push is P5's settings work.
- relay#459, decided by product: keep it. The first screen has no boxes,
  as decision 16 asks. After the first turn, decision 12's frame shows
  where the keys are.
- relay#460, decided by product: refusing a folder that already holds
  relay.edn is the safe choice, and `--data` covers a restored folder. A
  second Mac is outside E4's newcomer journey.
- relay#461, decided by product: keep the models-list check. It costs
  nothing and proves the key authenticates.
- relay#462, decided by product: keep No as the start. Starting a launchd
  service changes Kira's Mac, so it takes a deliberate yes.
- relay#463, decided by product: keep the latch per connection. Decision
  16 shows the sidebar when there is something to put in it, and
  recomputing after a restart does that.
- relay#412: Kira answered on 2026-11-20. Reopened conversations stay
  read-only, which is how they work now. Its live copy is in relay.p5b.

### Left for Kira

1. relay#458: the first screen starts with the keys typing in the prompt,
   an exception to decision 10's "landing never starts typing". Keep it?
   Recommendation: keep it, on the first screen only, where the prompt is
   all there is. Changing course later is one flag in relay-tui.
2. relay#464 and #465: when the keychain already holds `relay-anthropic`
   and the folder has no setup, first run stops at a notice, and so does a
   bare `relay` with a keychain key but no relay.edn. Recommendation:
   option B, use the stored key after a free check and say a saved key was
   found, so a reinstall goes through first run without a new key. It
   needs a short design for a run with no questions left. Keeping the
   notice now and changing later costs only that screen and its tests, and
   #456's docs wait on the answer.
