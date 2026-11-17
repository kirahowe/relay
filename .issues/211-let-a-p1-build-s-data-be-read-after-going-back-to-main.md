# Let a P1 build's data be read after going back to main

Filed from phase P1. Kind: stumble.

## Report

Data written by the P1 build cannot be read by main's relay, which prints "Upgrade relay before reading this log". A user who tries the build and goes back is stuck.

## Triage

- 2026-11-17 (product): dropped. Once P1 lands, main is the P1 build, so
  nobody goes back to a relay that cannot read the new log. Backward
  compatibility is not kept yet (Kira, 2026-10-23), and the refusal is
  clear and loses nothing.
