Filed from phase P2b (2026-11-18). Kind: deferred.

The relay-side full gate `bb verify --relay-tui-dir /Users/kira/code/projects/relay-tui.p2b` and relay-tui `make check` (race plus the deep TestSurfaceRules at 1000 checks) were not run. Only tier-1 `bb test` and `go test ./...` were. Run both before review.

## Triage after P2b (2026-11-18, product)

Now (P1). P2b cannot be marked ready for review without the full gate, as with relay#232 after P2 and the memory note that #64 slipped past on bb test alone.

## Seen again

- 2026-11-18 (from phase P2c, deferred): `bb verify --relay-tui-dir` and the live Haiku evals (form-entry-is-recorded, add-a-field-keeps-the-entries) were not rerun this round.
- 2026-11-18, from phase P2d (kind: deferred): I did not run the full gate `bb verify --relay-tui-dir ...` or relay's pentest; tier 1 (`bb test`) and relay-tui's `make check` are done. The orchestrator runs the full gate before review.
- 2026-11-18, from phase P2d (kind: deferred): The full `bb verify --relay-tui-dir ...` gate and the Haiku `form-entry-is-recorded` eval were not rerun this round. Relay's press state now reports :working for a closed memo whose wake is still running, so the Haiku eval is worth running once if the orchestrator wants a baseline for that change.
- 2026-11-18, from phase P2e (kind: deferred): Live Haiku form-entry-is-recorded eval not rerun: relay's code is unchanged by relay#315, so the earlier 3/3 run stands.
- 2026-11-18, from phase P2e (kind: deferred): The full `bb verify` gate and the form-entry-is-recorded live Haiku run were not repeated in this fix round.
- 2026-11-19 (P5a, a role that works on your files, decision 14): The full `lockf -k /tmp/relay-verify.lock bb test` run did not finish: it was queued behind another stream's bb test on the shared lock, with no output. It must be re-run, followed by the final `bb verify`.

- 2026-11-19 (from phase P2i Threads, deferred): bb verify and the adversarial/full review were not run in this fix round (only the tier-1 bb test gate and go test ./...)
- 2026-11-20 (from phase P5b, kind: deferred): `bb verify --relay-tui-dir ...` (the final full gate) was not run; only the tier-1 `bb test` was.
