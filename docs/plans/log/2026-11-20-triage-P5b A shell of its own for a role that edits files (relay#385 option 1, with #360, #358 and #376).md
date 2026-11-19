# 2026-11-20 triage after P5b, a shell of its own for a role that edits files

This is triage over the inbox after P5b: relay#385 option 1, a house per
`:edit` role, with #360, #358 and #376. P5b is committed in workspace
relay.p5b and has not landed. The architect ran first. This entry
records product's placements. The plan is docs/plans/app.md.

## The architect's shared cause

- relay#433 (new). The decision at fault is in factory's
  `skill/workflows/phase-loop.js`. The implement and fix briefs say "Do
  NOT commit" but never name the stages the loop runs itself, and every
  item under `deferred` is filed as an inbox issue. So each phase files
  the loop's own stages as leftover work: commit, integrate, the plan-log
  entry and the issue's move to review. The loop also has no
  adversarial-review stage, although relay's AGENTS.md requires one for
  security-relevant changes and the plan's P5 asks for one. Neither the
  P5a log nor the P5b log records such a review. relay#324 is the same
  kind of gap for the full gate. Symptoms: relay#427, #428, #429, #228,
  #283 (blocked on it, to record that the class closes with the fix),
  and the closed #170, #411, #409, #171. The instances need not wait:
  the coordinator can review and land P5b now. #428 is partly done (the
  plan log is in mwkrtpql), and #228 and #283 look stale because P2 and
  P2c have landed. Options: (1) the loop owns its stages end to end and
  gains a configured adversarial-review stage before Commit; (2) filter
  the deferred items and print a "review required" line; (3) keep it.

## Guarantees the architect named

- relay#427: relay's AGENTS.md (Verification) requires an adversarial
  review loop for security-relevant changes, and P5's text and P5a's
  triage require one for #385, so that "no session that can run in an
  `:edit` role's shell can hold outside text" holds. P5b was committed
  without it, so landing it (#429) before #427 breaks the rule. Already
  placed through #433; it is the coordinator's next step.
- relay#430: relay's AGENTS.md engineering rule to update README.md,
  resources/AGENTS.md and spec/relay.allium when behaviour changes. Load
  now refuses an untrusted `:house` mount that holds, sits inside, or is
  an `:edit` folder, and only the error message says so. Low stakes: the
  refusal is the safe direction. Placed now.

## Placements

### Now (ready, P1)

- relay#433, option 1: the same cause skipped a required review in two
  security-relevant phases in a row, and the rest of P5 (#386, #387,
  #363) is threat-model work too. Option 2 still leaves the review to
  someone acting on a line in a result, which is how it was missed
  twice. Option 1 also ends the commit, land and log noise every phase
  files. Build it before the next security-relevant phase goes out.
- relay#430: a guarantee as above. A line in the README and the spec,
  best landed with P5b.

### Later (ready, P3)

- relay#422: dead `remove!` and `build!` helpers. Kira never sees them.
- relay#423: a stray bracket in `reads-outside-problem`. Layout only;
  take it with #424.
- relay#424: require order and a simpler `read-acl`. Behaviour
  unchanged.
- relay#425: pure helpers for the house command's text. An optional
  refactor, nothing user-facing.
- relay#426: one more assertion on the files_move description. The
  enforcement mutants are already killed; only text a role reads is
  left.
- relay#431: the letter-case scratch test on a case-sensitive disk.
  Kira's Mac is case-insensitive, which is where it runs, and other
  machines are a non-goal here.

### Dropped

- relay#432: decided by product. Keep the new behaviour: the tick no
  longer starts a container no role holding `:shell` can use. It saves
  memory on Kira's Mac and changes no label or hold.

### Left for Kira

- relay#412 (question 1 below), carried over from P2i.

## Questions for Kira

1. relay#412: may a reopened conversation resume its session? It turns
   on resuming, which relay keeps off so no conversation carries
   another's history or labels, so it changes what a label means.
   Recommendation: keep reopened conversations read-only and let `n`
   start a new one. Changing course later costs only the resume path and
   its label restore, one field the thread carries under #421 option 1.

P5a triage's questions to Kira (a second JVM per `:edit` house, #370's
list, #376's ACLs, the workbook format, trying P5a on staging) are
recorded in that entry and not repeated here.

## Next

The coordinator runs the adversarial review of P5b by hand (#427,
read-only Codex with the threat model, or a fresh agent if Kira allows
it), fixes what is in scope, lands it with #430's doc line (#429), and
closes #428, #228 and #283 as done or stale. Then dispatch #433
option 1, so the next security-relevant phase, #386 (a tested
`relay.sheets`), gets its review from the loop rather than from memory.
#433 is factory work and does not touch Kira's journey, so #386 can be
built beside it if the coordinator runs that phase's review by hand.
