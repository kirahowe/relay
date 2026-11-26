# Write the threat model for relay as something other people install

## Context

Sent by the relay-macos session on 2026-11-14, through the coordinating
session. The text is that session's own.

Kira, 2026-11-14, in the relay-macos session: "i do want to turn this
into a product others can use." The threat model in AGENTS.md is for one
operator, and two of the things it leaves out stop holding when many
people run the same public code.

- "An attacker who studies relay's code to target Kira." An injection
  written against relay's own prompts then works on every install, so it
  is a generic attack.
- "A tool Kira configures with the wrong class or labels." Someone who
  signs up cannot be asked whether a remote tool is `edit` or `egress`.
  `relay connect` leaves that choice to the operator today, so a
  connector would have to arrive with its classes set.

## Acceptance criteria

- [ ] A threat model for relay as a product is written down, and says
  which of today's exclusions still hold.
- [ ] What it asks of relay has issues.

## Plan

## Log

- 2026-11-26: Kira agreed (decision 19 in `docs/plans/app.md`) that the
  threat model for other people speaks of "the operator", and that an
  operator's mistakes stay in scope. So every connection starts safe:
  read-only, its output treated as outside text unless the operator
  marks it as their own, and no tool that acts in the world can be
  turned on. relay proposes how a connection is classified, from the
  tool's own description, `--help` and MCP annotations, and the operator
  confirms it on relay's own screen. Annotations are written by the
  server, so they are a suggestion only. Following decision 18, the
  operator never chooses roles. The wording in AGENTS.md stays as it is
  while relay has one operator.
