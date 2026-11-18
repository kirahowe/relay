Kind: minor. Lens: architecture. Came from phase P2c.
File: /Users/kira/code/projects/relay/src/relay/core.clj

`:main-role` is added to the replayed state only by `inbound/current-state` when config is passed, so `core/arrangement` is quietly dependent on how its caller built the state. A caller that builds state with `core/replay` alone (as `workspace/pages-wire` or tools.clj:810 might) gets no board owner and no error. Fix: Pass the main role to `arrangement` explicitly, or add a test pinning that every wire path (hub, serve, cards wire) builds state through `current-state`.

## Triage after P2c (2026-11-18, product)

Now: the architect names a guarantee, decision 9 (relay, not the client, answers who owns a page, and every client gets the same answer). It is latent, but the fix is small: pass the main role to core/arrangement explicitly, so a path built on core/replay alone cannot send a board with no owner.
