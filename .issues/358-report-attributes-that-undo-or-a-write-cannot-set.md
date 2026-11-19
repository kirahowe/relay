# Report attributes that undo or a write cannot set

Kind: minor. Lens: correctness. File: src/relay/edit.clj.

## Context

`set-xattrs!` drops any attribute it fails to write, with no error, and `read-kept-xattrs` returns {} when the kept `.xattrs` file is unreadable. In either case `undo!` still tells the operator the file "is the version from before it", and README says undo restores "extended attributes such as Finder tags" exactly. Bytes and permissions are not affected, only tags and comments. Fix: Have `set-xattrs!` return the names it could not set, except the few system-owned ones such as com.apple.provenance. Have `undo!` and the write add a line naming any lost attribute. Treat a `.xattrs` file that exists but cannot be read as an undo-problem.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Now (P1). The architect names a broken guarantee: no data loss. Undo says the file is the version from before while Finder tags and comments may be gone, and README promises they come back exactly. Kira's tags on her finance files must not vanish without her being told. Take it with relay#376 so one change reports every attribute undo could not restore.
