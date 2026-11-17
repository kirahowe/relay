Filed from phase P2 (2026-11-18).

Kind: minor. Lens: correctness. File: src/relay/cards.clj.

Item as reported by the P2 review:

The new press-branch check at line 474 calls `surfaces/path-text`, which is declared private (`defn-` at src/relay/surfaces.clj:216). Babashka/SCI lets the call through, and the forms and buttons tests pass under bb. JVM Clojure refuses a cross-namespace call to a private var, so the namespace would stop loading if it ever ran on the JVM.

Suggested fix: Make `path-text` public in surfaces.clj (`defn`), or have surfaces expose a public helper such as `(surfaces/input-kind shown path)` that returns what is bound at a path, and call that from cards/decide.

## Triage after P2 (2026-11-18, architect)

Blocked on relay#234: each reader of a surface dispatches on input kind
for itself, and this finding is one of those readers.
