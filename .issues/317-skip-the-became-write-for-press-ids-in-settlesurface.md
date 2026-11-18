# Skip the Became write for press ids in settleSurface

Kind: minor. Lens: architecture. Came from phase P2e (relay#315).
File: /Users/kira/code/projects/relay-tui.p2e/internal/core/authority.go

settleSurface still sets Became for a button's press id even though the button wait now reads only Board.WholeSince (mayTake uses wholeFor for press ids). The Became write for press ids is unused bookkeeping.

Fix: Optional: skip the Became update when isPress(id) so the button path has a single source of truth.

- 2026-11-18 triage after P2e (relay#315), product: later, P3. Unused bookkeeping with no visible effect. Do it with relay#308's split, where arming moves out of board.go.
