# Name the columns in the page's Enter help row

Kind: minor. Lens: dogfood. Came from phase P2e. File: /Users/kira/code/projects/relay-tui.p2e/internal/core/keymap.go

## Report

On a page, the help row for Enter says 'edit the title, an item or a row, add on a + add line, …' and does not mention columns. On a tracker column the hint says 'enter rename', and Enter does rename it (confirmed).

## Fix

Add 'or a column' to the Enter row's text in keymap.go and update the keymap test. The clipped '?' overlay is tracked separately (relay#254).

## Triage after P2e (2026-11-18, product)

Later (P2). The column's own hint says 'enter rename', so the key can be found, but the help row should agree with it (E7). One line and a test; do it with the next keymap change. If relay#310 drops the column lines, the text changes with it.
