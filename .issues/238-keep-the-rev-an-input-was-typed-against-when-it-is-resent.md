P2 adversarial review (fresh agent, 2026-11-18), minor, in scope, low impact.
relay-tui reopen (board.go:813-831) refreshes Seen to the card's current rev
after a refused input. If a role replaced the components in between so that
/form/name sits behind a different label, the operator's resent text lands
under the new label while the old one is still shown as the prompt. Fix: keep
the old Seen for input ops so she looks at the card again.

## Seen again

- 2026-11-18 (from phase P2e, decision): After a refused field whose card a role changed, Enter alone cannot resend (Seen stays the rev she read, per relay#238); she presses Esc and re-opens the field.

