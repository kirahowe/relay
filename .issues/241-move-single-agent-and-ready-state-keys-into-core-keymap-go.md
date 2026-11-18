Filed from phase P2b (2026-11-18). Kind: minor. Lens: architecture.
File: relay-tui.p2b/internal/ui/keys.go and internal/core/keymap.go

There are now two keymap sources. Hub mode classifies keys through core.Classify. Single-agent mode and the ready, transcript and end-confirm states still use the ui classifiers (ClassifyMoving, ClassifyPane, ClassifyBoard and others). Hub mode still calls ClassifyMoving, ClassifyReady and ClassifyEnd. Single-agent mode also still draws the side pane. This is the half-finished state the summary already admits to. It is not data leakage, but E7's 'one keymap source' is only met for hub boxes and pages.

Fix: File an issue to move the single-agent, ready and transcript classifiers into core/keymap.go and drop the side pane there. Note in the README and plan that single-agent mode is not yet converted.
