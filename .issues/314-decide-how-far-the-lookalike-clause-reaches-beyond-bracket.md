# Decide how far the lookalike clause reaches beyond bracket classes

Kind: deferred. Came from phase P2e.

## Report

Bracket lookalikes beyond Unicode Ps/Pe (for example a lookalike made of other punctuation) are not covered. The threat model's lookalike line stops at the bracket classes.

## Triage after P2e (2026-11-18, product)

Placed now (P1): a gap in the same E6 lookalike guarantee as relay#148. Its reach is a question for Kira. Recommendation: extend the button-label check with Unicode's documented confusables data (UTS #39) for the bracket glyphs relay draws, rather than a hand list.
