# Name the one-key lifetime of Board.Arm, and clear it in one place

## Context

Kind: minor. Lens: architecture. Came from phase P2d.
File: /Users/kira/code/projects/relay-tui.p2d/internal/core/hub.go

Clearing Board.Arm for any operator event that is neither PaneKey nor KeyPressed is an implicit rule inside hubReducer.apply. It is also repeated at three other reset sites: keepBoardSelection, goTo and closePage. A new event type can therefore leave an armed editor alive. Fix: Add a short comment naming the invariant that Arm lives for one key. A later cleanup could clear Arm in a single place, at the start of boardKey and on focus change, rather than at each reset site.

## Acceptance criteria

- [ ] 

## Plan

## Log
