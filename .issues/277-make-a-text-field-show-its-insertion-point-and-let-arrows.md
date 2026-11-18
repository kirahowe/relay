Kind: minor. Lens: dogfood. Came from phase P2c.
File: internal/render

A text field being typed in has no visible insertion point. The terminal cursor is hidden (tmux cursor_flag=0) and the whole field is drawn in reverse video (SGR 7), so the trailing cursor cell looks like the rest of the field. Left/Right don't move the insertion point either: after Left×3, typing 'X' appended it at the end. The brief asks for 'a visible cursor' in the field being typed in, and the chat box does show the real terminal cursor. Fix: Draw the field's cursor cell differently (for example, unreversed or underlined on top of the reversed value), or place the real terminal cursor there as the chat box does. Let Left/Right/Home/End move within the value.

## Triage after P2c (2026-11-18, product)

Now. P2c's done criterion is that typing is always plain to see, and its brief asked for a visible cursor in the field being typed in. A field with no insertion point, where Left does not move, is a papercut Kira hits on the first typo in the grants form (E2, E7, decision 7).
