# Finish removing single-agent mode, with a dead-code check that sees exported names

## Context

Filed by triage's architect on 2026-11-18, at the end of P2c.

P2c dropped single-agent mode (relay#270, decision 10) by deleting its
reducer, its pane and its old classifiers. The state and test scaffolding
the two modes shared stayed: `core.State` still has the single-mode
scrollback fields, the saved view still has the items field, and every
package's tests still build on a `Single` harness. relay-tui's
`make check` runs gofmt, vet and the tests, with no dead-code check. The
staticcheck run a reviewer did by hand in P2b (relay#240) treats any
exported name as used, so nothing fails when an exported leftover stays.
Each reviewer finds a few by reading, and the rest wait for the next one.

Symptoms, all filed from P2c:

- relay#272: a comment in internal/core/keeptyping.go names the deleted
  `ReduceSingle`.
- relay#273: a 260-line test-only `Single` harness, with `Connected`,
  `SingleSurface` and copies in ui, render and wire, keeps single-mode
  vocabulary alive.
- relay#275: `Transcript` and `TranscriptAction` still name the removed
  transcript overlay, though they now scroll the conversation.
- relay#282: `Printed`, `TerminalReady`, `State.Printed` and
  `Transcript.Open` are single-mode scrollback leftovers, exported, so
  staticcheck does not flag them.
- relay#285: the saved view keeps `core.View.Items`, now always false.

Related: relay#270 (the decision to drop the mode), relay#240 (unexported
dead pane functions, which staticcheck does flag), relay#281 (README
wording about the old pane and conversation).

## Options

1. One sweep, plus a whole-program dead-code check in `make check`.
   Delete the leftovers above, rename the conversation scroll types, move
   the tests off the `Single` harness onto the hub reducer with one shared
   harness, and drop `View.Items` (no backward compatibility is needed
   yet). Then add a check that reports functions unreachable from
   `cmd/relay-tui` whether exported or not (`deadcode` from
   golang.org/x/tools), and fail on any new report. This removes the class: the
   next removal fails the gate until its leftovers go. It costs moving the
   tests, which is most of the work, and a new tool in the gate, which
   needs a Homebrew formula or a version pinned in go.mod's tools.
2. The same sweep without the check. It costs about the same today, but
   the next removal (the board's letter editors, the pane's last keys)
   leaves its own leftovers for review to find.
3. Fix each of the five as filed. It is cheapest per issue, but the
   harness keeps a `Single` state that invites bringing the mode back.

## Acceptance criteria

- [ ] An option is chosen, with the reason recorded here.
- [ ] relay#272, #273, #275, #282 and #285 are closed by it.
- [ ] No name in relay-tui says single, pane or transcript overlay for
  something that no longer exists.

## Plan

## Log

## Triage after P2c (2026-11-18, product)

Later. Dead code and names Kira never sees, and relay-tui works without the sweep. Option 1 is preferred: the sweep costs the same either way, and the whole-program check stops the next removal from leaving leftovers. Pin deadcode in go.mod's tool directives rather than installing it globally. Its five symptoms stay blocked on it.

## Seen again

- 2026-11-18, from phase P2d (kind: deferred): The pane's own hint strings in render/board.go (pr.keys, such as 'e retitle' and 'a add') are unreachable whenever a page is open, which is always in the hub. relay#294 owns that dead-code sweep. The core tests still use the Single harness that relay#294 will remove.

- 2026-11-18 (from phase P2e, deferred): render/board.go pr.keys strings still name e/a/E (dead in the hub, live only in single-pane goldens): relay#294 sweep.

