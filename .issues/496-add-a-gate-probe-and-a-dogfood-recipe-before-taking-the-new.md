# Add a gate probe and a dogfood recipe before taking the new phase loop

## Context

The factory's phase loop now refuses to run until the plan records a gate
probe, and refuses a user-facing phase when `factory.edn` has no `:dogfood`
recipe (factory rule 11, factory commits 5b70315 and b9b6638). Relay's plan,
`docs/plans/app.md`, has no `## Gate probe` section, and relay's
`factory.edn` has `:dogfood nil`. Once relay copies in the new
`phase-loop.js`, every phase is refused until both are added, or until
each run passes `unprobed` or `noDogfood` with a reason.

Related: factory#7, factory#9.

## Acceptance criteria

- [ ] `docs/plans/app.md` has a `## Gate probe` section with a break tried
  for each area the plan touches and what the gate did
- [ ] `factory.edn` has a `:dogfood` recipe that runs from a plain shell on
  a copy of real data
- [ ] The new `phase-loop.js`, `triage.js` and `experience.js` are copied
  into `.claude/workflows/`

## Plan

The factory's plan template (`skill/templates/plan.md`) has the section to
copy.

## Log
