Filed from phase P2f (2026-11-19). Kind: minor. Lens: architecture.
File: internal/render/hub.go

hubConv is now ~220 lines and mixes status building, bottom assembly, tall-draft trimming and pane sizing. This phase added another status/foot branch set and a trim step. HubFrame also gains merged/room/foot fields that only panels reads. Not a layering violation, since everything stays in render. Fix: If touched again, extract the status-line selection into its own pure function (for example hubStatus) and file it as an issue. No change needed for this phase.
