Filed from phase P2 (2026-11-18).

Kind: decision. Item as reported by the P2 review:

relay does not clear the form after a press: the steward does, per guidance. Clearing in relay would be one rule but would make every form non-retainable. Which do you prefer?

## Triage after P2 (2026-11-18, product)

Left in the inbox as a question for Kira. Recommendation: keep it as built (the steward clears the form, per guidance) while she tries the slice; if real use shows a stale form or duplicate entries (relay#209), make relay clear a form after a press by default. Changing course later costs one rule in press handling and a guidance line.

## From the P2 adversarial review (2026-11-18)

The steward clearing the form can lose what Kira typed. If she presses Add
and starts typing the next entry while the steward's wake runs, the steward
reads the card at the newer rev, records the memo's values, then clears her
half-typed second entry with `data ""`. The rev check does not help, because
the steward read after she typed. The window is a whole wake. The reviewer's
fix: clear the context fields in the same transaction as the press (the memo
already holds the values). This argues for relay clearing the form, which is
the other answer to this question.

## Triage after P2b (2026-11-18, product)

Now (P1), still blocked on relay#268. It loses what Kira types during a wake (recoverable from the log). Asked of Kira again with relay#268: the recommendation is now that relay clears the fields in the press's own step.
