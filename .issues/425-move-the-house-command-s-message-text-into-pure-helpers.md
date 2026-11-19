# Move the house command's message text into pure helpers

## Context
Kind: minor. Lens: architecture. File: src/relay/cli.clj.

The `house` command function grew large. It now holds the label, mount-listing, status, remove and build message-building logic inline in the imperative shell. The pure text assembly (status lines, remove summary) could be tested on its own. Fix: Optional. Move the message assembly into small pure helpers, such as `status-lines` and `remove-summary`, taking the status data and keys-in-use.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed later (P3): optional refactor toward functional core in the house command; nothing user-facing.
