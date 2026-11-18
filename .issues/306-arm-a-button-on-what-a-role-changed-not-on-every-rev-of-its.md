# Arm a button on what a role changed, not on every rev of its card

## Context

Filed by triage's architect on 2026-11-18, after P2d.

The abstraction at fault is the card's single `rev`, used by relay-tui as
the identity of what the operator saw. relay bumps one counter for every
write to a card: a role's component change, the operator's own field save,
and the field clearing that relay#268 made part of a press. relay-tui folds
that rev into the button's id (`core.PressID(card, rev, component)` in
internal/core/authority.go), and a new id re-arms the button for ArmDelay
(the relay#98 rule that she sees a button unchanged before a key can press
it). So her own save looks to the client like a role changing the card
under her.

Symptoms:

- relay#304: after an Enter-save on the last field, relay's answer bumps
  the rev and re-arms the button, which adds the wait the P2d walk felt.
  P2d kept it, since skipping it touches the arming rule.
- relay#249: P2c's walk pressed about 0.5 s after saving the last field and
  nothing happened, with no message. A second Enter fired it. Same path.
- relay#287: a press while her own save is in flight is refused as busy,
  because the client cannot act until the save's new rev arrives.
- relay#238: after a refused input, relay-tui refreshes Seen to the card's
  current rev. It cannot tell her own writes from a role's, so a role's
  relabel in between is taken as seen.

Related: relay#151 (a key acts on the target she saw; its option 1 names
"a surface input's path with the card's rev" as the target id), relay#98,
relay#268.

Decision 9 is fixed: what changed and who changed it is relay's data, and a
client does not work it out from its screen. Each option keeps that.

## Options

1. relay sends a second number with each card, the rev of the last change a
   role made (or of the card's components), next to `rev`. Clients key
   arming and Seen on it, so the operator's own saves and a press's clearing
   never re-arm a button, and a role's change always does. This removes the
   class for every client. It costs a field in the cards wire, the fold that
   keeps it, docs/client-protocol.md and the spec, and a property test that
   operator-only writes never change it. The arming rule itself is
   unchanged, so it may not need Kira's yes, but it is the relay#98 family:
   ask her with the options.
2. relay-tui remembers the revs its own ops produced and skips re-arming on
   those. Cheaper, all in one client, but each client has to copy it, which
   decision 9 rules out, and a role write landing between her op and its
   answer is hidden.
3. Fix the symptoms as filed: shorten ArmDelay after a save, add the
   relay#249 test, keep busy. Cheapest now. The wait after a save stays,
   and the next operator write on a card (relay#112's put-back) brings the
   same case again.

## Triage after P2d (2026-11-18, product)

For Kira, left in the inbox. Recommend option 1 (relay sends the rev of the last role change; clients arm and keep Seen on it), placed now at P1 once she says yes. The press right after a save that does nothing hits the grants walk on every entry (E2). Option 3 costs less now but leaves the wait, and relay#112 brings it back. Choosing option 2 or 3 first and moving to 1 later throws that work away.

## Kira, 2026-11-18

Option 1. A button waits only after a role changes its card (decision 11). Planned as P2e.

## Seen again

- 2026-11-18 (from phase P2e, decision): Arming now runs from when the card came on screen as a role left it, not from the cursor reaching the button. This is what lets a press right after an Enter-save go through, but it also means moving onto a button with j/Tab on a page that has been up a while is pressable at once. Conservative alternative: exempt only the Enter-save landing. I chose the general reading of decision 11.


## Triage after P2e (2026-11-18, product)

Placed now (P1). Kira chose option 1 (decision 11), and it is P2e's scope. The arming half now goes through relay#315's option 1; the ArmRev on the wire stays as built.
