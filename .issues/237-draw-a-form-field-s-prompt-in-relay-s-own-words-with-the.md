P2 adversarial review (fresh agent, 2026-11-18), minor, in scope (role text in
relay's chrome). relay-tui internal/core/board.go:1216 sets Prompt to the
role-written field label, and internal/render/board.go:570 draws it bold in the
input footer, where relay's own prompts go ("new item", "title"). Outsider is
hard-coded false there, and relay-tui's own link breaking is skipped. A label
like "title" or "Reply to steward" reads as relay's input. Fix: put relay's own
word in the prompt ("field" plus the label in quotes), and pass
c.Surface.Outsider. Related to relay#233.

## Triage after P2b (2026-11-18, product)

Now (P1), still blocked on relay#233. It breaks E6 and the lookalike clause.
