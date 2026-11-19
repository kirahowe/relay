# Add the end-to-end scratch-backstop test through the REPL

Kind: minor. Lens: tests. File: test/relay/repl_test.clj.

## Context

The fix for the scratch-backstop finding added the stubbed cases (["contaminated" "private"], ["mail:eve@example.org" "private"], ["web:example.org"], ["contaminated"]) in edit_test, and they kill the mutant. The unstubbed end-to-end case the finding also asked for is still missing: sh from a contaminated session with the stand-in runner, then a clean session's file_write refused. The link from real scratch labels to the edit refusal is covered only in two separate pieces: repl_test shows scratch carries the labels, and edit_test stubs shell/scratch-labels-now. Fix: In repl_test, using the stand-in runner: run sh or clojure_eval with labels ["contaminated" "private"]. Then call tools/call! "file_write" for an :edit role with labels ["private"], without with-redefs, and assert it is refused with #"scratch directory has held text from outside" and that core/edit-calls is empty.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Now (P1). The architect lists it with the guarantees: decision 14's split by task has no end-to-end proof from real scratch labels to the file_write refusal. Per the independent-oracle and every-bug-gets-a-test rules it goes with whichever change relay#385 makes, since that change moves the backstop and needs this test to show it still holds.
