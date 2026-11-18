Filed from phase P2b (2026-11-18). Kind: minor. Lens: architecture.
File: relay-tui.p2b/internal/core/hub.go, internal/render/hub.go, internal/render/pane.go

This diff leaves code unused that was live at the parent revision (staticcheck U1000, compared against @-): (*hubReducer).focusedExited in core/hub.go, paneShown and paneView in render/hub.go, and paneRenderKeys in render/pane.go. This is the old right-pane path that decision 9 removes for hub mode. The unused functions that were already there (sidebar, roleRow, onScreen) are not part of this diff.

Fix: Delete focusedExited, paneShown, paneView and paneRenderKeys, along with any tests that only cover them.

## Triage after P2b (2026-11-18, product)

Later (P3). Dead code Kira never sees. Cheap on its own; relay#270 removes the rest of the pane code.
