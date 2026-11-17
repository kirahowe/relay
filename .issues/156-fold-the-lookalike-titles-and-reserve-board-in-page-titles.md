Filed from phase P1. Kind: minor. Lens: dogfood. File: src/relay/places.clj.

A role can make a page titled "Board" (or "board"). `decide` returned `[place/added {:card 1 :place {:kind page :title Board}}]`, and the sidebar would then list two identical "Board" rows, one of them relay's own. It is a small step against E6, which says a role-built screen must never look like relay's own. Titles that differ only by an invisible or lookalike character (e.g. "Grants" plus U+200B, or a fullwidth "Ｇrants") also make separate pages that look the same once drawn. Fix: In `title!`/`place-of`, refuse a title whose normalized form is "board" (any title relay reserves). Apply relay.text's hidden-character and lookalike folding to `normal` before comparing titles, so lookalikes find the existing page instead of making a twin.

## Triage (2026-11-17, after P1)

Placed now at P1: it breaks E6 and the threat model's lookalike-characters clause.

## Triage after P2 (2026-11-18, architect)

Blocked on relay#233. relay#156's reserved word and fold, and relay#217's
bypasses of them, are two rounds of the same defect: a deny-list
guarding a role-written title drawn in relay's chrome.
