Kind: stumble. Came from phase P2c.

The page title showed 'Grant applicationscond' after I mistyped. I had pressed k off the top of the page and 'Second' was typed somewhere. The garbage persisted after a redraw with ctrl+l and on every later visit. I don't know how the keystrokes reached the title. It may be a real bug where stray typing can edit a page title, or a rendering fault.

## Triage after P2c (2026-11-18, architect)

Likely path, found by reading relay-tui.p2c: k off the top put the
cursor on the page's title line, `e` there opens the retitle editor
filled with the title (`startEdit`, internal/core/board.go), and "cond"
was typed into it and saved. Blocked on relay#271: a letter that starts
an editor is the class that issue removes.

## Triage after P2c (2026-11-18, product)

Now: the architect names a guarantee (no data loss from a mistake, and decision 9/10's rule that landing on something never starts typing). A stray letter retitled a page in Kira's name. Raised to P1; it stays blocked on relay#271, whose widened option 1 covers the board's letter editors.
