# Update the undo docstring in relay.serve

Kind: minor. Lens: architecture. File: src/relay/serve.clj.

## Context

The undo docstring still refers to relay.moves/undo!, but the function now goes through edits/undo-outcome. The `relay.moves` require was swapped for `relay.edits`, so the file now reaches moves only through edits. Fix: Update the docstring to say it covers both write undo and move undo.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log
