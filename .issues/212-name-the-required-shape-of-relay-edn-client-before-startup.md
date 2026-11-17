# Name the required shape of relay.edn :client before startup

Filed from phase P1. Kind: stumble.

## Report

Setting up a test run needed a hand edit: relay.edn :client must be a vector. The error message for a string was clear but only appeared after relay refused to start.

## Triage

- 2026-11-17 (product): later, ready at P3. Only a hand edit hits it, and P4's first run writes relay.edn itself (E4).
