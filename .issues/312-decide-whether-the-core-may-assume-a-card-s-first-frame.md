# Decide whether the core may assume a card's first frame shows it as it came

Kind: decision. Came from phase P2e. File: relay-tui.p2e, core stamping of the first frame.

## Report

The core stamps a card's first frame as 'whole since the card came'. This relies on the shell sending a frame at card open, which it does, since `WantsDrawn` now fires for any open surface card.

If Kira wants the core strict even without that contract, the test helpers must send an early frame. The phase judged the current choice proportionate.

The assumption is the one a blocking finding from the same review (arming from the first frame after a card was off screen) says fails in some cases. Read that issue alongside this question.

## Question for Kira

Keep the first-frame stamp relying on the shell's frame at card open, or make the core strict and have the test helpers send an early frame?

## Seen again

- 2026-11-18, from phase P2e (kind: deferred): relay#312 can close as answered (no frame means not seen).
