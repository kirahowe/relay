# Connect a local CLI from /setup, run with no network on copy-on-write folders

## Context

Kira, 2026-11-26 (decision 19 in `docs/plans/app.md`): relay should be
generic, like opencode but for personal agents. What a person connects
varies from one person to the next, and much of it is small local CLIs
that nobody else uses. relay today connects remote MCP servers
(`relay connect`) and folders (`:house :mounts`), but has no way to give
a role a CLI.

A CLI is hard to allow safely by classifying its commands: one binary
both reads and writes (`gh issue list`, `gh issue comment`), and flags,
aliases and subcommands such as `gh api -X POST` defeat any pattern.
This issue avoids classifying commands. A CLI connection runs with no
network, against a copy-on-write view of the folders it is given. It
may do anything inside that view. What it changed comes back as a
changeset, which Kira applies or discards, as file moves with undo do
today. With no network and no writes outside the copy, any command is
safe to run.

The parts:

- A connection names the binary, its folders, and what its output is:
  Kira's own writing or outside text. relay proposes that from the
  CLI's `--help` and its folders, and Kira confirms it in `/setup`
  (decision 3). Following decision 18, she never picks a role: relay
  decides which roles get the CLI from the labels and the split by
  task.
- It runs in the house's container with `--network none`, never in the
  steward's own shell and never on the Mac directly.
- Where a connection runs is a setting (a runner), with the local
  container as its only value for now. relay#487 adds sprites as a
  second value without a redesign.
- A CLI that needs the network is refused here. relay#488 is the path
  for those.

First slice: Kira connects the `issues` CLI from `/setup`, and the
steward builds a Projects page from what it reports across her
projects. Today she uses a one-off notebook for that.

## Acceptance criteria

- [ ] `/setup` lists "A command-line tool" and connects one by its
  path, with the proposed description shown and applied only by Kira's
  press.
- [ ] A connected CLI runs in the container with no network, and a test
  shows a command that tries to reach the network fails.
- [ ] A CLI's writes to its folders come back as a changeset that is
  applied only by Kira and can be undone, and nothing outside the copy
  changes before that.
- [ ] Its output carries the labels the connection gives it, and
  outside text is handled as outside text everywhere else in relay.
- [ ] The runner is a config value with one allowed value, the local
  container.
- [ ] On artificial data, the steward builds a Projects page from the
  `issues` CLI, end to end in relay-tui.

## Plan

Belongs with P5e (the rest of `/setup`'s list). Threat-model work: full
loop and an adversarial review.

## Log

- 2026-11-26: filed from the conversation in which Kira set decision 19.
