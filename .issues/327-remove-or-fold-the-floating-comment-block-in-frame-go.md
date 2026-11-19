Filed from phase P2f (2026-11-19). Kind: minor. Lens: architecture.
File: internal/render/frame.go

The new floating comment block ('Every box is drawn the same way...') sits between framed and panel, detached from any declaration. It duplicates the panel doc comment and the file header, which already says the keys box has an accent frame. Fix: Delete the floating block or fold its last sentence into panel's doc comment.

## Triage (2026-11-19, after P2f)

Placed later (P3). Code shape only; Kira never sees it. relay#343 rewrites framed2 in the same file, so delete or fold the block there.
