P1 adversarial review (fresh agent standing in for Codex), 2026-11-17. Minor, in scope; no guarantee broken. Probes are in the session scratchpad.

A page title is drawn in relay chrome (render/hub.go:340 panel border, where a role name sits, and the Pages list). Only "board" is reserved. "Board." and B plus combining low line pass, and so do role ids and titles ("steward") and panel names ("Roles", "Pages"). The TUI drops the outsider flag the wire sends. Fix: refuse titles that fold to board after stripping punctuation and combining marks, refuse role ids, role titles and panel names, and show the outsider mark beside the title. Relates to E6 and relay#156.

## Triage after P2 (2026-11-18, architect)

Blocked on relay#233. relay#156's reserved word and fold, and relay#217's
bypasses of them, are two rounds of the same defect: a deny-list
guarding a role-written title drawn in relay's chrome.

## Triage after P2d (2026-11-18, product)

Raised to P1 (now), still blocked on relay#233: the architect names it as breaking E6 and the threat model, since role-written titles can draw as relay's own chrome.
