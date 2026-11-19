# Offer no undo on a write stuck in writing

## Context

## Acceptance criteria

- [ ] 

## Plan

## Log
From the adversarial review of P5a, cosmetic: ready.clj:554. An item stuck in :writing offers an undo that is always refused.

## Triage after P2i (2026-11-19, product)

Placed later, with #390: cosmetic, an undo offer on a write stuck in writing is always refused, so nothing is lost.
