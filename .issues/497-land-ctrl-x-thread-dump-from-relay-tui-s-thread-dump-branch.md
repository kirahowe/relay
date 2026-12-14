# Land ctrl+x thread dump from relay-tui's thread-dump branch

## Context

relay-tui's "Save the shown thread's raw record with ctrl+x" (commit 28c33ba, pushed as the `thread-dump` bookmark) is the client side of `relay dump`. It was written on Nov 26 and never landed. It now sits rebased on top of the paste stack on main, with its conflicts resolved, and builds.

It adds a ctrl+x row to the typing and conversation help. At the 34-row size in TestHubHelpListsTheKeys, the typing help then no longer fits its pane: the overlay is cut off at the top, losing the "typing · keys" title and the alt+1 row, so the test fails. main passes. This is #254: the help overlay can't scroll on a short terminal.

## Acceptance criteria

- [ ] ctrl+x saves the shown thread's raw record, from the conversation and while typing to it
- [ ] The typing help shows every row, including ctrl+x, at 100x34
- [ ] `go test ./...` passes in relay-tui with the change on main

## Plan

Land #254 first, then rebase `thread-dump` onto main and run the suite.

## Log

- 2026-12-14: Rebased onto main and pushed as `thread-dump` while clearing the machine for a wipe. Only TestHubHelpListsTheKeys fails.
