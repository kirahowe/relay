# Assert the files_move mounted-folders sentence names Finance

## Context
Kind: minor. Lens: tests. File: src/relay/tools.clj.

Part of prior finding 2 is still open. The mutant on line 1491 survived: putting the `mounted` list back to `(shell/mount-paths (:house config))` passed all 58 tests in houses-test and files-test. With that mutant, Books' Finance :edit folder, which is mounted in its own house but is not a :house mount, drops out of the 'folders mounted for your shell ... stay where they are' sentence that the files_move tool shows. The fix now kills both the moves.clj enforcement mutant and the trusted-list mutant, so what is left is only description text. That is why it is rated minor here. Fix: In houses_test/a-files-role-cannot-move-a-strangers-file-into-an-edit-folder, also check `(str/includes? d (str "The folders mounted for your shell ("))` and that the sentence names `fin`. Or check `(str/includes? d fin)` inside the mounted clause.

Came from phase P5b, A shell of its own for a role that edits files (relay#385 option 1, with #360, #358 and #376).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5b (2026-11-20, product)

Placed later (P3): the enforcement mutants are already killed; what is left is the description text files_move shows a role. Kira never sees it.
