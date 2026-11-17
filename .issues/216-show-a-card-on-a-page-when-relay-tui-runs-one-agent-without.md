P1 adversarial review (fresh agent standing in for Codex), 2026-11-17. Minor, in scope; no guarantee broken. Probes are in the session scratchpad.

relay-tui internal/core/board.go:389 Shown: once relay sends pages, the board draws only the board page cards, and only hub.go sets b.Page. In single-agent mode (relay-tui -- relay acp <role>) a card on a page appears nowhere. Nothing is destroyed; hub mode shows it. Fix: without a pages UI, ignore the arrangement or list page cards on the board under their page name.
