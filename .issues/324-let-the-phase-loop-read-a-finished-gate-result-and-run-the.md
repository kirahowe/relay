# Let the phase loop read a finished gate result, and run the full gate itself

## Context

Filed by triage's architect on 2026-11-18, after P2e's phase loop
(relay#315) ran out of fix rounds. The one blocking item left was not a
defect in P2e's code. It was "tier-1 gate result not yet available: bb
test was still running (empty log) when I had to return" (now under
relay#232).

The decision at fault is in factory's
`skill/workflows/phase-loop.js`: a model turn decides whether the gate
passed. `verify` is a Haiku agent told to run `lockf ... bb test`
(about 2.5 minutes, plus any wait on the lock that other sessions share).
CTX tells it to use `run_in_background` and wait for the notification.
When the agent returns before the run ends, the loop records an unknown
result as a new gate failure. That failure counts as blocking, uses up a
fix round, and ends the loop as "not converged". The loop also never
reads factory.edn's `:full-gate` (`bb verify`), so the full gate runs
only when someone remembers to run it, and every phase reports it as
deferred.

Symptoms, one per phase since P1:

- relay#232: P2 and now P2e, gate-incomplete reported as blocking.
- relay#168: P1 and P2, `bb verify` with pentest not run.
- relay#255: P2b, P2c, P2d and P2e (twice), full gate and the live
  Haiku eval not run.
- relay#228 (P2) and relay#283 (P2c), and relay#170 (P1, dropped):
  commit or integrate left undone. These are the same handoff from the
  loop to the coordinator, filed as issues because the loop did not
  finish its own stage.

The memory note on relay#64/#73 records a change that got past review on
`bb test` alone.

## Options

1. The gate runs as code, and the loop reads its exit. A blocking
   wrapper (a factory bb task such as `bb gate-run`) takes the lock, runs
   the gate in the foreground, and writes one result file with the exit
   status and failing test names. The verify step reads that file and
   classifies only the failures it lists. A missing or unfinished result
   means "run again", never a blocking finding, and costs no fix round.
   The loop runs `:full-gate` the same way once before Commit. relay#232,
   #168 and #255 then close with nothing left to do per phase. Cost: a
   bb task in factory, a change to phase-loop.js's verify and Commit
   stages, and a test of the workflow with a gate that is slow or holds
   the lock.
2. Keep verify as an agent, but tell it not to return without the
   gate's EXIT line, and add a full-gate stage in the same style. Less
   to build. A model still decides whether the run finished, so the
   class stays possible, only rarer.
3. Keep it as is. The coordinator re-runs the gates by hand after each
   phase and triage files the same items again. Every phase pays a lost
   fix round when the gate is slow and the same three issues get another
   "seen again".

## Related

relay#168, relay#170, relay#228, relay#232, relay#255, relay#283,
relay#315.

## Acceptance criteria

- [ ] 

## Plan

## Log

- 2026-11-18 triage after P2e (relay#315), product: now, P1, option 1. The gate's result is read from code, and the loop runs :full-gate itself. A slow gate cost P2e its last fix round, so relay#311's and relay#148's fixes are still not on main, and every phase since P1 has deferred bb verify (relay#232, #168, #255). Options 2 and 3 keep a model deciding whether a run finished.
