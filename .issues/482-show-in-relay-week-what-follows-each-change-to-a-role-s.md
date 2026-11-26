# Show in relay week what follows each change to a role's skills and notes

## Context

Source: Harness² (Xu et al., Google Research, arXiv 2610.14224,
https://github.com/google-research/harness2). The paper keeps the model
fixed and improves the harness around it: prompts, skills, scripts and
memory. Kira read the summary on 2026-11-26 and asked for relay to take
its lessons.

Roles already improve themselves. `resources/AGENTS.md` tells them to
update their skills and notes whenever they learn something, and relay
records each write in the log, along with the wake that made it. The
daily note shows the changes made by sessions that read outside text.
Nothing shows whether a change made later wakes go better or worse.

The paper's results bear on that:

- Its closest match to what relay does now is direct refinement, with no
  comparison runs and no evidence gate, and that variant lost the most:
  Code fell from 73.4 to 63.2 and Web from 69.9 to 65.0.
- Its library admits a lesson only when observed behaviour supports it.
  "Selecting an output alone does not establish transferability."
- Its failure analysis found that a wrong premise spread through every
  later candidate and cost 2 to 11 points. In relay that would be a wrong
  lesson in a role's notes or skills shaping every wake after it.
- Skills mattered most among the components (5.3 points lost on
  removal), so they are worth measuring first.

Running a wake two or three times to compare harnesses, as the paper
does, is not an option for live relay: a wake acts (memos, drafts,
calendar and reminder writes), and the cost would multiply. This issue
asks for measurement from what the log already holds instead.

The paper's safety model is out of scope and should not be copied. It
relies on telling the model not to follow embedded instructions, and
its executors run with open network access and Codex's sandbox off.
Kira's view: "that is a joke". Relay's labels, holds and the daily
note's changes-to-check stay as they are.

## Acceptance criteria

- [ ] `relay week` (text and `--json`) lists each change to a role's
      skill or notes in the window: role, which skill or notes, when, and
      the wake that made it.
- [ ] For each change it shows the wakes of that role that followed,
      until the next change to the same skill or notes or the window's
      end: how many, how many were flagged good or bad, and how many
      failed a health check. The same counts for the wakes before the
      change, for comparison.
- [ ] Counting is a pure function over log records, with a
      property-based test (for example, every wake in the window is
      counted once, either before or after each change).
- [ ] `README.md` and `spec/relay.allium` describe the new section.

## Plan

Open. Settle these when the work starts:

- Whether "wakes that followed" means wakes that had the changed skill
  in their prompt, or every wake of the role. The first is more exact
  but depends on what the log records about each prompt.
- Whether `relay traces` should carry the same link (change id on the
  span) so the numbers can be read in an OTel viewer.

A possible later step, not part of this issue: once there is data, ask
roles to name in a skill or notes change what happened that taught them
(a wake, the operator's words), and to cut lessons that later wakes
contradict. That is a change to role instructions and needs an eval
case.

## Log

- 2026-11-26: filed from the Harness² reading.
