# Decide whether armed editors stay on a, A, e and E

## Context

Kind: decision. Came from phase P2d.

Armed editors (a, A, e, E): I made them get an editor ready (a foot message), and Enter then opens it. The alternative is to remove those letters and give the board add and rename another Enter route, for example a '+ add item' line or Enter on an item renaming it. I chose arming because it removes no function and keeps one visible change (e then Enter), which the triage note already told Kira about. Confirm or choose the alternative.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2d (2026-11-18, architect)

This decision is the cause of relay#297 and relay#301, which are blocked on
it. Arming a letter editor keeps a one-key mode that changes as a side
effect of a letter, the class relay#271 removes elsewhere. Its lifetime is
cleared at four sites (relay#297), and its hint needs its own test
(relay#301). The alternative (an Enter route such as a "+ add item" line
and Enter on an item to rename) leaves no armed state, so #297 and #301
close with nothing to do. Keeping the arm means doing both.

## Triage after P2d (2026-11-18, product)

For Kira, left in the inbox. Recommend the Enter route (a '+ add item' line, Enter on an item to rename): it matches decision 9 (Enter goes in or starts typing), leaves no armed mode, and closes relay#297 and #301 with nothing to do. Keeping arming means doing #297 and #301 now; switching later throws them away and changes the board's keys a second time.

## Kira, 2026-11-18

The Enter route: "+ add item" lines and Enter to edit replace a, A, e and E (decision 11). Planned as P2e.

## Triage after P2e (2026-11-18, product)

Placed now (P1). Kira chose the Enter route (decision 11), and it is P2e's scope, which has not converged. It closes relay#297 and #301 and finishes relay#271.
