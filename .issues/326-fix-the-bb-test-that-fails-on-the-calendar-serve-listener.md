Filed from phase P2f (2026-11-19). Kind: deferred. From phase P2f.

Pre-existing and unrelated to this phase: relay.calendar-serve-test/the-service-serves-the-calendar-on-its-listener fails under `bb test` and `bb verify`. It fails alone too. My guess, unconfirmed, is that it adds an event dated 2026-10-20 and `src/relay/ics_feed.clj` drops events more than a day old against the real clock (today is 2026-11-19). This needs an issue, filed from the orchestrator's checkout, and a fixed clock or a relative date in the test. It blocks a green tier-1 gate until fixed.

## Seen again
- 2026-11-19, phase P2f (decision for Kira): The tier-1 gate fails on relay.calendar-serve-test/the-service-serves-the-calendar-on-its-listener. It is not caused by this phase. Decide whether to treat it as a known failure for this landing or have someone look at it first.

## Triage (2026-11-19, after P2f)

Placed now (P1). The tier-1 gate is red for every phase until this is fixed, so P2f cannot land green and nothing after it can either. Product's answer to the 'decision for Kira' above: do not land over it as a known failure; fix the test (a fixed clock or a date relative to now) before P2f lands. It needs no decision from Kira.
