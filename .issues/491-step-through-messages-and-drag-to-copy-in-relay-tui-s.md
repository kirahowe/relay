# Step through messages and drag to copy in relay-tui's conversation

## Context

relay-tui takes the mouse so the wheel can scroll, so the terminal's own
selection never reaches the conversation. Copying text out of relay-tui
was one of Kira's main struggles. The first step landed on relay-tui's main
on 2026-11-26 as rpqxtsom ("Copy a reply or the conversation with y and
Y"): inside the conversation, `y` copies the reply in view and `Y` copies
the whole conversation, through OSC 52.

Kira then asked for message navigation like her slk fork has, and for
click to copy as in Claude Code's TUI. She answered these on 2026-11-26:

1. Click to copy means drag to select: drag over any text in the
   conversation, it highlights, and releasing copies exactly that. The
   wheel still scrolls, and dragging past an edge scrolls.
2. `j` and `k` in the conversation step message by message, the
   operator's and the role's, with a `▌` bar on the selected one, and `y`
   copies the selected message. The references under a reply become
   reachable once that reply is selected (Enter or Tab into them).
   shift+up and shift+down, pgup and pgdown, and the wheel still scroll
   by lines and pages.
3. The clipboard write goes through `pbcopy` and OSC 52 both, as slk
   does, so Terminal.app works locally and an SSH session reaches the
   client's clipboard. Do not sniff environment variables for SSH; send
   both every time.

slk (~/code/projects/slk) is the prior art: message selection
(docs/STATUS.md), the drag state machine in internal/ui/drag.go and
reducer_mouse.go, and the clipboard notes in
wiki/Clipboard-and-OSC-52.md.

What rpqxtsom settled, which this keeps:

- A copy is the text as drawn (render.entryAs at a width that wraps
  nothing, ANSI stripped), never the markdown source. The source can hold
  text the screen never draws, such as a link title, and spacing a URL
  parser skips, such as a tab inside a defanged address. A Codex review
  found both. A drag selection copies screen cells, so it has this
  property already; the selected-message `y` must keep it.
- A key replayed after connecting copies nothing (core.Copy.Replayed).
  A press or drag of the mouse during connecting must not either.
- The copy and its tests live in internal/render/copy.go, copy_test.go
  and internal/ui/copy_test.go. The property test checks with its own
  oracle that no hidden character and no live address leaves a
  contaminated reply.

## Acceptance criteria

- [ ] j and k step between messages with a visible selection, and the
  keymap, help, hints and README agree (keymap tests).
- [ ] y copies the selected message as drawn; Y still copies the whole
  conversation.
- [ ] Dragging selects text with a highlight and copies it on release;
  dragging past the top or bottom scrolls.
- [ ] The wheel still scrolls the conversation.
- [ ] The clipboard is written by pbcopy and by OSC 52.
- [ ] Tests for each, including that a selection copies only what was
  drawn and a mouse event during connecting copies nothing.
- [ ] A Codex review round, since this touches what leaves a
  contaminated reply.

## Plan

## Log

- 2026-11-26: filed with Kira's three answers above, to start in a clean
  session.
