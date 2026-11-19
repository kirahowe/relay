# Clean up the old shared-house state and container after the move to per-role houses

## Context

## Acceptance criteria

- [ ] 

## Plan

## Log
From the adversarial review of P5b, out of scope (a resource leak, no exposure): the pre-change shell/container.edn and the old lock are never cleaned up; if no shell role is left without :edit, the old relay-shell-<h> container has no state directory, so retire-stale! never removes it.
