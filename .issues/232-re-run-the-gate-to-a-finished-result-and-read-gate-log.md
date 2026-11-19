Filed from phase P2 (2026-11-18).

Kind: blocking. Item as reported by the P2 review:

gate failure gate-incomplete: bb test had not written its EXIT line when this turn ended; the result is unknown, not failing. Re-run or resume the gate and read the final tail of gate.log before judging green.

## Triage after P2 (2026-11-18, product)

Placed now at P1. P2 cannot be judged green, or the slice marked landed, until bb test finishes and gate.log shows the result.

## Seen again

- 2026-11-19, from phase P2g (kind: deferred): the P2g log says `make check` passed before the final `hubBottom` extraction. The full `make check` was rerun afterward and exited 0, but the log was not updated to say so.
- 2026-11-18, from phase P2e (kind: blocking): gate failure tier-1 gate result not yet available: bb test was still running (empty log) when I had to return. No failures have been classified. The run needs to finish and be read before green can be set.
