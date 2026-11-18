Kind: deferred. Came from phase P2c.

Stale or duplicate wake spawns between a wake-now! and the wake registering in the log are covered only by wake/start refusing a busy role; I added no separate guard.

## Triage after P2c (2026-11-18, architect)

Three callers can ask for the same wake: the press's own `:wake` effect,
`wake-pending` on every `:log-changed` and `:tick` (src/relay/hub.clj),
and `relay tick`. Between `spawn-wake!` and the wake's `:wake/start` in
the log, `roles-to-wake` still lists the role, so a second spawn can
start, and only wake/start's busy refusal stops it. No guarantee breaks:
the second process is refused before it calls a model.

## Triage after P2c (2026-11-18, product)

Later. No guarantee breaks: a second spawn is refused at wake/start before it calls a model, so Kira sees nothing. A guard is hardening for when wakes get busier.
