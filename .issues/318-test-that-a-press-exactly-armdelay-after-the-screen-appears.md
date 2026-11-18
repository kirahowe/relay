# Test that a press exactly ArmDelay after the screen appears is armed

Kind: minor. Lens: tests. Came from phase P2e (relay#315).
File: internal/ui/connect.go

Mutant survived: deleting the new `m.tellCardDrawn()` in `settled` (the one real frame reported when the replay ends) leaves every test green. The only test on that path, TestALiveXRightAfterTheScreenAppearsDoesNotPressAHeldFocus in internal/ui/restore_keys_test.go, sends a live x 50ms after settle. That x has its own frame reported at 50ms, so the second x at +ArmDelay is armed either way.

The mutant is safe, because a missing frame only delays arming. It is a liveness gap: without that call, the first press made exactly ArmDelay after the screen appears is wrongly refused with 'too soon', and no test notices.

Fix: Add a ui test: heldHub with keys that focus a button, then advance the clock by exactly core.ArmDelay with no other message, then send one live space. Assert it sends one press. This test fails if the settled frame is removed.

- 2026-11-18 triage after P2e (relay#315), product: later, P2. A missing test, not a bug: the code is right today. It guards P2e's done-criterion that a press goes through once the wait has passed, so it is worth a small test soon.
