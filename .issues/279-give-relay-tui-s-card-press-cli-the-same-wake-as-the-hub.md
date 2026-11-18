Kind: deferred. Came from phase P2c.

`relay card press` on the CLI does not spawn the wake; only the hub path (relay acp and relay serve) does.

## Triage after P2c (2026-11-18, architect)

In relay.p2c the hub also asks for a wake on every `:log-changed`
(`wake-pending` in src/relay/hub.clj), and serve's log watcher sees a
write from the CLI. So a `relay card press` wakes the owner at once
whenever `relay acp` or `relay serve` is running. The gap is only a CLI
press with neither running, where the next tick takes it up. No shared
cause with relay#284.

## Triage after P2c (2026-11-18, product)

Later. The gap is only a CLI press with neither relay acp nor relay serve running, and the next tick takes it up. Kira presses in relay-tui, which goes through the hub.
