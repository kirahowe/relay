Filed from phase P2i Threads (decision 15). Kind: minor. Lens: architecture. File: src/relay/hub.clj

threads-request takes `msg` and never uses it. threads-wire also recomputes `retired?` from the hub clock even though threads/of-role already set it, so the rule runs in two places. Fix: Remove the unused `msg` argument. Keep a single recompute site and comment that it exists so ticks retire threads between log changes.
