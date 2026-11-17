# Check workspace state before a walk relies on the brief

Filed from phase P1. Kind: stumble.

## Report

The brief says both workspaces have uncommitted fixes in @, but @ was empty in relay.p1 and relay-tui.p1, with the P1 changes already committed. The walk covered those committed workspace builds, not main.

## Triage

- 2026-11-17 (product): dropped from relay. It is about the experience
  walk's brief, not anything Kira sees in relay, and the walk did cover
  the committed P1 builds. If it recurs it belongs in factory's
  experience workflow.
