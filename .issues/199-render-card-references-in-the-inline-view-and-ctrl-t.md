# Render card references in the inline view and Ctrl+T transcript

Filed from phase P1. Kind: minor. Lens: correctness.
File: /Users/kira/code/projects/relay-tui.p1/internal/render/view.go, /Users/kira/code/projects/relay-tui.p1/internal/render/transcript.go

## Report

The fix runs namedCards only on the hub conversation path (hub.go:462). The inline view (view.go:248) and the Ctrl+T transcript (transcript.go:26) still pass s.Entries straight to entriesAs, so a reply's raw [[card:N]] still shows as markup in both.

Fix: run namedCards(s.Entries, board) at those two entriesAs call sites too. Where no board is to hand, use cardRefName with an empty board, which gives "a card". Add one render test per path.

## Seen again

- 2026-11-17: Deferred from P1: the Ctrl+T transcript view still shows raw [[card:N]], since it has no board access. Same cause as the Report above, so it is folded in here.

## Triage

- 2026-11-17 (product): later, ready at P2. Raw [[card:N]] in the inline view and Ctrl+T is the same reading problem as relay#180, which is at P2. Nothing blocks the slice.
