# Order edit's requires and simplify read-acl to one ls call

## Context
Kind: minor. Lens: architecture. File: src/relay/edit.clj.

`[babashka.process :as proc]` was added after `clojure.string`, out of alphabetical order in the ns :require. `read-acl` also runs `ls -lde` and then a second `ls -ld`, and the ACL lookup sits in the pure-ish edit ns beside the other edge helpers. It works, but the fallback is convoluted. Fix: Put the require in alphabetical order. Simplify `read-acl` to one `ls -lde` call, with the '+' mode check as the only fallback.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed later (P3): tidiness in relay.edit, behaviour unchanged. Take it with #423.
