Filed from phase P2b (2026-11-18). Kind: minor. Lens: correctness.
File: relay-tui.p2b/internal/ui/button_test.go

The fix covers Enter (TestEnterPressesOnlyFromAnArmedLiveKey) but leaves out the suggested flow test: save a field with Enter so the focus lands on the button, then press Enter again within ArmDelay. By reading the code it is safe: pressing() names a surface only on a Button, and its PressID changes the surface id, which re-arms. No test pins that path.

Fix: Add a ui test in hub_forms_test.go: type into the field before the button, press Enter to save, press Enter again at once, and assert no press op and TooSoonNote.

## Seen again

- 2026-11-18, phase P2b (kind: deferred): No test for saving a field with Enter and then pressing Enter on the button within ArmDelay. Same test as above.

- 2026-11-18: 2026-11-18, phase P2b (kind: deferred, separate item in the same review): No test for saving a field with Enter and then pressing Enter on the button within ArmDelay.

## Triage after P2b (2026-11-18, product)

Later (P2). By reading the code the path is safe; the test only pins it. Run it with relay#268, which changes how a press re-arms.
- 2026-11-18 (from phase P2c, stumble): A press made about 0.5s after saving the last field did nothing, with no message. A second Enter fired it. The step 4 'pause a moment' hint suggests this is known; a newcomer would assume the button is broken.
