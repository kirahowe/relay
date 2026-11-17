# Add lookalike titles and a tracker and note to the I2 properties

Filed from phase P1. Kind: minor. Lens: correctness.
File: /Users/kira/code/projects/relay.p1/test/relay/places_test.clj

## Report

The carry-over fix asked to extend the I2 generators. They are unchanged: `titles` has no hidden-character, fullwidth or "Board" variants, and the test world has no tracker or note. The new folding and one-slot rules are covered only by example tests (page-titles-are-folded-and-board-is-reserved, a-page-is-one-slot), not by the I2 properties.

Fix: add lookalike variants such as "Gr​ants" and fullwidth "Ｇrants" to `titles`, add an active tracker and an active note to `world`, and in i2-the-arrangement... assert that no two shown pages share a folded title.

## Triage

- 2026-11-17 (product): placed now, ready at P1, with relay#156. The
  guarantee relay#156 gives (E6, the lookalike clause) is only checked by
  example tests, and the plan makes I2 a property target. Land the
  generators with relay#156's change.
