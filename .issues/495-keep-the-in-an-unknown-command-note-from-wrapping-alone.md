# Keep the // in an unknown-command note from wrapping alone

## Context

Found while fixing relay#490. In relay-tui at 120 columns, the note for an
unknown slash command (`unknown command /x · available: /setup · to send
a line that starts with /, type //`) wraps so that the closing `//` sits
alone on the second line. It reads as stray punctuation.

## Acceptance criteria

- [ ] At 80 and 120 columns the note either fits on one line or wraps
      with `//` beside the words that explain it.

## Plan

## Log

- 2026-12-05: Filed as a leftover from relay#490.
