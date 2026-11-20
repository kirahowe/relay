# Keep the phase loop's own stages out of what it files, and run the adversarial review it skips

## Context

Filed by triage's architect on 2026-11-20, after P5b (relay#385
option 1).

The decision at fault is in factory's `skill/workflows/phase-loop.js`.
The implement and fix briefs say "Do NOT commit", and the loop then
takes whatever the implementer lists under `deferred` and sends it to
triage as `kind: deferred` inbox issues. The implementer is never told
which stages the loop runs itself, so it reports those stages as left
undone: the commit, the integrate, the plan-log entry and the issue's
move to review. Every phase files them, and triage then drops them
("the coordinator's step, not an issue") or places them as P1 work.

The loop also has no stage for the adversarial review that relay's
AGENTS.md requires for security-relevant changes, and that the plan's
P5 asks for ("threat-model work, so it runs ... with the full loop and
an adversarial review"). Its correctness lens is one fresh Claude agent
inside the panel, not the read-only Codex loop (or a fresh-agent stand-in
Kira allowed) that runs until a round finds no in-scope defect. Neither
the P5a nor the P5b log records one, so the review happens only when
someone remembers it. relay#324 already covers the same gap for the full
gate (`:full-gate`, `bb verify`), which the loop never reads.

Symptoms:

- Open: relay#427 (no adversarial review of P5b), relay#428 (plan log
  and move 385 to review; the log is in fact written, in mwkrtpql),
  relay#429 (commit and land P5b; the three commits exist in relay.p5b,
  only landing is left), relay#228 (commit and integrate P2's fix round;
  P2 has since landed) and relay#283 (integrate P2c; landed 2026-11-18).
- Closed: relay#170 and #411 (both dropped as the coordinator's step),
  #409 (a note for whoever lands), #171 (a humanizer pass on wording).

The blocked-by edges mean "this class closes with the fix". They do not
mean the instances wait on factory. The coordinator can review and land
P5b now, and #228 and #283 look already done.

## Options

1. The loop owns its stages end to end. The implement and fix briefs
   name what the loop does after them (commit, plan log, integrate,
   issue to review, full gate per relay#324, adversarial review), and
   say `deferred` is for work the phase leaves undone, not for those.
   triage.js drops any deferred item that names a loop stage, and a run
   that stops short returns its unrun stages in the result for the
   coordinator rather than as issues. factory.edn gains a per-phase or
   per-path switch (for relay: labels, holds, tools, network, approvals,
   the shell) that adds an adversarial-review stage before Commit: a
   read-only `codex exec ... < /dev/null` against both diff revs, or a
   fresh agent where Kira allows it, at most three rounds, with
   out-of-scope findings filed as minors. This removes the class. Cost:
   changes to phase-loop.js and triage.js, a factory.edn key, and a
   workflow test with a stubbed reviewer.
2. Filter only. The loop drops deferred items about commit, land, log
   and status before triage, and lists "adversarial review required" in
   its result when the phase touched a security path. Less to build,
   but the review still depends on the coordinator acting on a line in
   the result, which is how P5a and P5b missed it.
3. Keep it as is. Triage drops or places the same three or four items
   after every phase, and the coordinator runs the review by hand when
   it remembers.

## Related

relay#324, relay#150, relay#427, relay#428, relay#429, relay#228,
relay#283, relay#170, relay#411.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed now, option 1. Two security-relevant phases in a row (P5a, P5b) skipped the adversarial review that relay's AGENTS.md and the plan's P5 require, and the next P5 work (#386, #387, #363) is threat-model work too. Option 2 still leaves the review to someone acting on a line, which is how it was missed twice. Option 1 also stops every phase filing its own commit, land and log steps as inbox noise. Do it before the next security-relevant phase is dispatched; the coordinator reviews and lands P5b by hand now.

- 2026-11-20 triage after P4, architect: two more symptoms. relay#452 (record P4 in the issue files and the plan log, the class relay#349 also covers) and relay#455 (run relay-tui's gate and the final bb verify, the class relay#324 and relay#255 cover). Both are the loop's own stages, filed as deferred work.
