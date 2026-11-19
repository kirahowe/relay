# Decide what contaminated scratch does to file writes

Kind: decision.

## Context

Contaminated scratch blocks writes until the shell restarts. The scratch directory is shared by every role in a data directory, so one role that read a stranger's mail and then ran a shell command stops every `file_write` until `relay house down`. I took this conservative path, since the alternative is a separate container per role. Options: (a) keep it; (b) a per-role scratch or container for roles with `:edit`; (c) a clear-scratch operation that resets the labels.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log
