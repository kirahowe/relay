# Let a phase's landing move its issues to review and record it in the plan

## Context

Filed by triage's architect on 2026-11-19, from the inbox after P2g.

The decision at fault is in factory's `skill/workflows/phase-loop.js`.
A phase knows nothing about the tracker. Its args are a phase id and a
free-text brief, and its Commit stage writes one new plan-log file and
runs `bb integrate`. Nothing tells the loop which issues the phase takes
on. Nothing moves them to review when it lands, and nothing writes the
"Landed ..." line under the phase in `docs/plans/app.md`. The coordinator
does all of that by hand after each phase, and falls behind. Triage then
reads statuses that are out of date. A phase that is told not to touch
the tracker or the plan files the leftover work as a chore.

relay#324 covers the gate and the commit and integrate handoff. This is
the step after that: closing the loop on the tracker and the plan.

Symptoms:

- relay#347 (P2g): the plan's P2g entry is not written.
- relay#348 (P2g): #343, #344 and their related issues are not closed
  or moved to review.
- Issues whose fixes the plan says have landed still read ready or
  blocked: relay#107 (P2), relay#268, #271, #258, #270 (P2c), relay#277,
  #274 (P2d), relay#306, #302, #239, #148, #315 (P2e), and #311 and #290.
  The P2c triage said "move to review when P2c lands" for three of them,
  and it never happened. The P2f triage asked the coordinator to check
  five of them again.
- Indirectly, the per-phase chores relay#228 and #283 and the stale
  try_it text in relay#276 and #320. These are the same hand-off, which
  the loop leaves for someone else.

Stale statuses do harm. `issues next` and triage's guarantee list
present fixed issues as open. For example, relay#239 (a blank `--data`
falling back to the live data directory) still reads ready after P2e
landed its fix.

## Options

1. The phase takes its issue ids as data. The phase loop gets an
   `issues` arg (or reads ids from the plan's phase entry). After
   `bb integrate` succeeds, a code step runs `issues review <id>` for
   each one with the landing commit as the receipt, and writes the
   phase's "Landed <date> (<repo> <change>)" line into the plan with
   the plan-log file. If integrate fails, nothing moves. The class goes
   away, and triage reads true statuses. Cost: a change to phase-loop.js
   (arg, Commit stage, a small code step), a plan-format convention for
   the landed line, and a workflow test where the integrate step fails.
2. Keep the coordinator's hand step and add a check. Triage's first
   step lists issues named in a "Landed" plan entry or a landed log
   that still read ready or blocked, and reports them. Less to build.
   It still depends on someone acting on the report, so the class only
   becomes visible.
3. Keep it as it is. Each phase files "update the plan" and "update the
   issues" chores, and triage keeps asking the coordinator to move
   statuses by hand.

## Acceptance criteria

- [ ] 

## Plan

## Log

- 2026-11-19 triage architect: filed. Blocks relay#347 and relay#348.
  Related to relay#324, which covers the gate and integrate half.

## Triage after P2g (2026-11-19, product)

Later (P2), option 1, dispatched next. It blocks no part of the slice and no
experience goal, but the plan is the single source of truth for every
phase agent and it already says nothing about P2g, which P2h waits on.
Option 2 only shows the class and option 3 keeps it. After it lands, sweep
the stale statuses it lists once by hand (relay#107, #268, #271, #258,
#270, #277, #274, #306, #302, #239, #148, #315, #311, #290), each checked
against main.
