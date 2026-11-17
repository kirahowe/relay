Filed from phase P1.

Kind: minor. Lens: architecture. File: src/relay/places.clj.

The `move` op's `to` indexes the raw :pages list, including pages that hold no live surface, which arrangement hides. A client or role moving to position N may land somewhere other than N in the list they see, so the documented "position among the pages after the board" is not exactly true. Fix: Resolve `to` against the visible arrangement (pages with live cards) in decide, or document that hidden pages count.

## Dropped by triage (2026-11-17, after P1)

The P1 code in relay.p1 already resolves `to` against the pages the client sees, as the architect found, and relay#185's option 1 removes `to` within a page. Nothing is left to do.
