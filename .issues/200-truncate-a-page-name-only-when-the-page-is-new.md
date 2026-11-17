# Truncate a page name only when the page is new

Filed from phase P1. Kind: minor. Lens: correctness.
File: /Users/kira/code/projects/relay-tui.p1/internal/render/hub.go

## Report

pagesPanel truncates every page name to inner-len("new")-1, even on pages that carry no "new" mark. Long titles on old pages are cut four columns earlier than they need to be.

Fix: narrow the width only when the page is fresh: w := inner; if fresh { w = max(inner-len(newMark)-1, 1) }.

## Triage

- 2026-11-17 (product): later, ready at P3. Long titles on old pages lose four columns. Cosmetic.
