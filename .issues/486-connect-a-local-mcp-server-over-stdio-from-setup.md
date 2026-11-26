# Connect a local MCP server over stdio from /setup

## Context

Kira, 2026-11-26 (decision 19 in `docs/plans/app.md`): a person connects
whatever folders, CLIs and MCP servers they use. `relay connect` handles
remote MCP servers over HTTP, with each tool's class and labels and its
definition pinned by digest. Many MCP servers run only as a local
process over stdio, and relay cannot connect those.

A local server is a process on the Mac, so it gets the same treatment
as a CLI (relay#485): it runs in the house's container, with no network
unless a later issue gives it some (relay#488), and only on the folders
its connection names. Its tools are classified as `relay connect`'s are.
MCP's tool annotations (`readOnlyHint`, `destructiveHint`,
`openWorldHint`) are written by the server, so relay may use them to
propose a class but never as the decision.

## Acceptance criteria

- [ ] `/setup`'s MCP item connects a server by its command, as well as
  by URL, and Kira's press applies it.
- [ ] The server runs in the container, with no network and only its
  named folders, and a test shows it cannot reach the network.
- [ ] Each tool's class and labels are proposed, shown and pinned as
  remote tools are, and a changed definition is caught as it is for
  remote ones.

## Plan

Belongs with P5e, beside "MCP services (`relay connect` started from the
screen)". Threat-model work: full loop and an adversarial review.

## Log

- 2026-11-26: filed from the conversation in which Kira set decision 19.
