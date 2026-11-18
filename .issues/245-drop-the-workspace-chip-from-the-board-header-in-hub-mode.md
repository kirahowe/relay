Filed from phase P2b (2026-11-18). Kind: minor. Lens: dogfood.
File: relay-tui.p2b/internal/render/board.go

The Board page header still shows the removed workspace toggle: 'b  workspace 0' at the right of 'Board 0' (board.go:513, paneHead with pane.go:322 chip("b", ...)). In hub mode b does nothing, which I confirmed by pressing it.

Fix: Don't draw the 'b workspace N' chip in hub mode, where the pane is gone. Keep it only for single-agent mode, which still has the pane.
