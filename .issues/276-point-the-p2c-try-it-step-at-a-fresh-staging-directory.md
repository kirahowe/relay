Kind: minor. Lens: dogfood. Came from phase P2c.
File: docs/plans/log/2026-11-18-P2c.md

Step 1 of the implementer's try_it fails as written: `bb staging init /Users/kira/code/projects/.relay-p2c-try` exits 1 with 'is not empty. Pass --force…', because that directory already exists and has a used log (9 events). Kira would then be trying the phase on someone else's half-used data. Fix: Point try_it at a fresh directory, such as /Users/kira/code/projects/.relay-p2c-tryit (the commands in try_it below, which I ran as written).

## Triage after P2c (2026-11-18, product)

Now. Kira tries each slice herself, and step 1 of P2c's try_it fails as written on a used directory. Point it at a fresh staging directory before P2c goes to her.

## Seen again

- 2026-11-18 (from phase P2e, minor): The try_it in the P2e log (docs/plans/log/2026-11-18-P2e.md) does not work as written on fresh staging, in three places. (1) A fresh staging directory has an empty board ('Board 0 / no cards'), so 'Enter on a card' has nothing to act on. (2) Right after the page, it says 'Go to the end of a checklist: a + add item line'. But the steward builds the page's checklist from A2UI CheckBox components, which get no '+ add item' line (confirmed: j to the end of 'Next steps' shows none). The '+ add' lines exist only on checklist and tracker cards on the board. (3) 'Walk the form with Enter' does not say that opening a page puts the cursor on the title, so the first Enter opens the title editor, not the Name field. Fix: Change the try_it text to: press j onto Name before using Enter; then ask the steward for 'a checklist card called Packing and a tracker card called Leads on my board'; then point to the '+ add item', '+ add row' and '+ add column' lines on those board cards, not on the page.

