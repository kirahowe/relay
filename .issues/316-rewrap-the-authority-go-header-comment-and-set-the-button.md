# Rewrap the authority.go header comment and set the button wait apart

Kind: minor. Lens: architecture. Came from phase P2e (relay#315).
File: /Users/kira/code/projects/relay-tui.p2e/internal/core/authority.go

The package header comment (lines 15-21) was edited in place and now has one run-on line: 'Saying no, cancelling and going back need nothing. Replayed input' is glued after the new WholeSince sentence and not rewrapped.

Fix: Rewrap the paragraph and give the button wait its own sentence or paragraph.

- 2026-11-18 triage after P2e (relay#315), product: later, P3. A comment's wrap; Kira never sees it. Fold into the next change to authority.go.
