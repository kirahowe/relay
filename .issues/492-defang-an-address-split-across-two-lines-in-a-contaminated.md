# Defang an address split across two lines in a contaminated reply

## Context

Found on 2026-11-26 while testing relay-tui's copy (rpqxtsom). In a
reply written under contamination, markdown such as "https:" then a
newline then "//evil.example/x?d=secret" is drawn on two lines: "https:"
and "//evil.example/x?d=secret". render.Defang works line by line and
finds an address only by its scheme or "www.", so neither line is broken,
and the host's dots stay whole.

A terminal links neither line, so nothing on screen can be clicked. The
risk is a paste: a browser's address bar drops line breaks from pasted
text, so the two lines, copied together and pasted there, make a live
URL. The copy property test in relay-tui (internal/render/copy_test.go)
leaves out the newline case for this reason. It is the screen's
defanging, not the copy's, so it is filed apart from that change.

A possible fix is to defang the reply's text as a whole, across line
ends, before it is drawn, or to break the dots of any host-shaped word
after "//" in a contaminated reply.

## Acceptance criteria

- [ ] An address split across lines in a contaminated reply is drawn
  broken.
- [ ] The relay-tui copy property test covers the newline separator
  again.

## Plan

## Log
