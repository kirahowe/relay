# Refuse a blank --data rather than falling back to the live data directory

## Context

## Acceptance criteria

- [ ] 

## Plan

## Log

relay's `data-dir` (src/relay/cli.clj) treats `--data ""` as no `--data` and
reads `~/.config/relay/config.edn`. A shell variable that is set in one
terminal and not another turns `--data "$d"` into `--data ""`, so a command
meant for artificial data can reach the live data directory. This happened in
the try commands for the first slice (2026-11-18): `d` was set only in the
first terminal. Refuse `--data` given with a blank value, and keep the
fallback only for a missing flag.

## Triage after P2b (2026-11-18, product)

Now (P1). It breaks a guarantee: a blank `--data` reaches Kira's live data, and it already happened in the first slice's try commands.
