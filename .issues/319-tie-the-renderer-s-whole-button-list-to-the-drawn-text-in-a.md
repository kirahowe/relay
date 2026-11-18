# Tie the renderer's whole-button list to the drawn text in a property

Kind: minor. Lens: tests. Came from phase P2e (relay#315).
File: internal/render/pane.go

The renderer's per-button `Whole` computation decides what counts as whole on screen for arming. It is checked only by fixed examples in internal/ui/tall_card_test.go (too tall to fit, scrolled away, resized, too small). Those examples did kill the partial-visibility and missing-top-bound mutants.

The core property TestPressesAreArmedWhateverTheKeys takes Whole from its own generator, and the ui surfaceRun property's onScreen oracle has no press/button case, so no property ties the reported Whole list to the screen text across random widths, heights, scrolls and layouts.

Fix: Add a press case to the onScreen/authorized oracle in internal/ui/surface_test.go, or write a render property. For random button cards, sizes and scroll positions, assert that an id is in cs.Whole exactly when the button's whole label, from '[' to ']', appears in the drawn window (read from ansi.Strip of the frame, not from the renderer's own row map).
