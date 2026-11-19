# Name the shell rule in relay.example.edn's :edit comment

Kind: minor. Lens: correctness. File: setup/relay.example.edn.

## Context

The :edit comment says only a role that "has :shell and reads no outside text" may have :edit. It doesn't mention the new sibling rule: no other :shell role may read outside text either. The same file's :house example mounts an untrusted Downloads folder. A setup that follows the comments (steward with :shell reading mail, or a Downloads mount, plus a books role with :edit) is refused at load, and the reason only shows up in README. Fix: Add a clause to the comment: every role with :shell shares one container, so no other :shell role may read outside text, and every house mount must be :trusted true. Point to README: Working on spreadsheets.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log
