# Show how a prompt change altered behaviour in bb eval --compare

## Context

Source: Harness² (Xu et al., Google Research, arXiv 2610.14224,
https://github.com/google-research/harness2). Kira read the summary on
2026-11-26 and asked for relay to take its lessons.

The paper's per-task loop, Propose–Probe–Compose, runs the current
harness and one or two edited harnesses on the same task, then judges
the edits by how behaviour differed: whether an edit fixed what it
targeted, changed nothing, or caused a regression. This works without a
ground-truth verifier. Without it the results dropped sharply (Code from
73.4 to 63.2 with direct refinement).

Relay can't do this with live wakes, which act and cost money. Its evals
are where it fits: staging data, stand-in tools, the same case under two
versions of the prompts. `bb eval --compare <old-run> <new-run>` already
puts the pass rate, Wilson interval and cost per wake side by side and
names the cases whose pass rate fell. It says nothing about behaviour.
A case can pass at the same rate while the role does something quite
different, and the graders only see what they were written to check.
The paper's failure analysis also found regressions where a weaker run
was chosen, or where a change addressed something other than what was
being judged. Pass rates alone hide both.

Not to copy: the paper's safety model, which asks the model not to obey
embedded instructions and runs executors with open network access and
Codex's sandbox off. Evals keep running on staging with the stand-in
tools.

## Acceptance criteria

- [ ] For each case in both runs, `--compare` shows what the role did
      differently, read from the trials' transcripts: the tool calls by
      name and count, memos sent, closed and blocked, and turns per wake,
      old against new.
- [ ] It names the cases whose behaviour changed while their pass rate
      did not, as well as the ones whose pass rate fell.
- [ ] The contrast is computed by a pure function over the two runs'
      records, with a property-based test (for example, comparing a run
      with itself reports no change).
- [ ] `test/scenarios/BASELINES.md` says how to read the new output.

## Plan

Open:

- Structured counts come first because no model is needed. A model
  summary of how two transcripts differ could come later, for the cases
  flagged as changed. Decide whether it is worth the eval spend once the
  counts exist.
- relay#193 (merging several runs into one baseline) is related; this
  issue does not depend on it.

## Log

- 2026-11-26: filed from the Harness² reading.
