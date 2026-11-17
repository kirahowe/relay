Filed from phase P1.

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p1/internal/core/status.go.

The hint "l board (N)" counts every card, placed ones included, so it disagrees with the board itself. Live: with Grants placed, the hint read "l board (1)" and the board showed "Board 0 / no cards". With two placed pages it read "l board (2)". The board view filters placed cards, but status.go:71 sets `PaneItems` to `len(a.Board.Cards)`. Fix: Count only cards on the board page (the `cards` list of the arrangement's `board` entry, or `len(b.Listed())`) in status.go:71. Add a test that a placed card does not raise the board count.
