# Reword the P2e try_it line about the Name line and the add rows

Kind: minor. Lens: dogfood. Came from phase P2e (relay#315).
File: /Users/kira/code/projects/relay.p2e/docs/plans/log/2026-11-18-P2e.md

The try_it line "press `j` onto the Name line first (the cursor starts on the title) to see the `+ add item` and `+ add row` lines" does not match what the user sees. The checklist and tracker cards the steward made ('Concert prep', 'Volunteers') have no Name line. '+ add item', '+ add row', the column lines and '+ add column' all show as soon as the card opens, before any j. The cursor does start on the title, which has no visible marker (the status line says 'enter retitle').

Fix: Reword it as: 'Open each card. The cursor starts on the title; the last lines are + add item (checklist) or + add row, the column lines and + add column (tracker). Press G to go to the last line and Enter to add one; press j onto an item and Enter edits it, Space ticks it.'

- 2026-11-18 triage after P2e (relay#315), product: later, P2. The try_it line is in P2e's log, which has not landed yet. The coordinator can apply the suggested wording when it commits P2e, so Kira tries it from correct steps; otherwise fix it with the next log entry.
