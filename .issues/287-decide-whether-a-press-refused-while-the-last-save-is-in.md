Kind: decision. Came from phase P2c.

A press while the previous op for the same card is in flight: opening the next field no longer waits, and Enter on it before relay answers is refused as 'busy' until the answer arrives. Alternative: queue the save.

## Triage after P2c (2026-11-18, product)

Later, and kept as built. A save answers in milliseconds on one Mac, so Kira would need to type a whole field faster than that to see 'busy', and the refusal loses nothing. Queue the save only if real use shows the refusal.

## Seen again

- 2026-11-18 (from phase P2e, minor): A press that comes while the last field's save is still in flight is dropped without telling the user (#287, left as built). To reproduce: fill Name, Funder and Amount on the role-built Grant applications page, then send Enter Enter in one write (tmux send-keys Enter Enter, so about 0 ms apart). The log shows the three input ops and no press. busyNotice ('Still sending the last change; that key was not sent.') is set, but CardOpDone clears it a few ms later, so it is never visible. The button still shows the previous press's '✓ Steward is done', which reads as if this press worked. With a 20 ms or 80 ms gap the press went through, so the roleRev fix holds at human speed. Only a near-instant second Enter (paste or key repeat) hits this. Fix: When a press is refused as busy, keep busyNotice until the next key instead of clearing it on CardOpDone, and replace the button's old press state with it. Better: queue the press behind the in-flight save (it is already Chained for fields) and send it against the rev the save returns.


- 2026-11-18 (from phase P2e, deferred): relay#287 left as built: a press while her own save is in flight is refused as busy until relay answers.

- 2026-11-18, from phase P2e (kind: minor): Reproduced: if Enter on the last field and Enter on the button reach relay-tui in the same input write (tmux send-keys Enter Enter, which is like a paste or a very fast double tap), the second Enter is dropped as busy. busyNotice is set and then cleared by CardOpDone a few milliseconds later, so the user never sees anything and nothing is pressed (the log has the deadline input and no press). With 40 ms or 200 ms between the keys the press goes through as try_it says. This is relay#287, which triage kept as built. It is reported here because try_it says 'Enter again at once'. Fix: Leave it under relay#287. If it gets fixed, keep the busy notice up until the next key, rather than clearing it on CardOpDone, so a dropped key is never silent. Or queue one press behind the in-flight save of the same card.
