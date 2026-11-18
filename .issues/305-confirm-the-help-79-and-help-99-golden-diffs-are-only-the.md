# Confirm the help_79 and help_99 golden diffs are only the help-legend edits

## Context

Kind: decision. Came from phase P2d.

The `help_79` and `help_99` goldens in relay-tui were also rewritten by the `-update` run this round. They were already modified before this round, and the diff stat showed 18 changed lines each. I did not inspect those two diffs, so confirm they are only the earlier #293 help-legend edits and not something this round changed.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2d (2026-11-18, product)

Now, P1. P2b's done criterion is that the help screen, the README and the keymap tests agree (E7). An unread golden rewrite can bake a wrong help legend into the oracle. Read the two diffs before P2d is integrated.
