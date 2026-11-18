# Arm buttons from the first frame drawn after a card was off screen

Kind: blocking. Lens: correctness. Came from phase P2e. File: /Users/kira/code/projects/relay-tui.p2e/internal/core/authority.go

## Report

The fix for prior finding 1 (noteWhole/cameFor) assumes that the first frame of a card shows what was on the screen as it came. It stamps every button whole in that first frame with zero time, so those buttons wait only from CardCame.At.

That assumption fails when the first frame under a new cardKey arrives long after the card came. paneCard returns CardScroll{} while !frameDrawn() (the terminal is too small, or input is held while connecting), and noteWhole returns early for it, so Whole keeps the old key.

Scenario: a card is open with the focus on its box and the terminal too small. A role changes the card at t1 (ArmRev bumps, CardCame=t1). At t2=t1+1h the operator enlarges the terminal, and the first real frame shows every button whole. Its buttons are stamped zero, so cameFor gives t1. A Tab at t2+10ms and a press at t2+20ms go through, although the label has been on screen for 20ms.

relay#98's guarantee, as noteReveal's comment states it, says a button 'brought back by x or a resize' must be seen for ArmDelay. Reveal.N covers this only for the button that already had the focus.

I confirmed it with a scratch test in a copy of the workspace (scratchpad/rt/internal/core/zz_scratch_test.go): 1 press op is sent. Stamping `at` on every frame instead breaks TestOnlyARolesChangeStartsTheWait and TestSaveThenArrowBackToTheButtonStillPressesAtOnce, because those tests send no frame when the card arrives.

## Fix

The fix has to tell 'first frame as the card came' apart from 'first frame after the card was not drawn'. In noteWhole, when a CardDrawn/PaneKey frame reports the card is not drawn (v.Card != c.ID or an empty CardScroll while cardKey != ""), record that on Whole, e.g. Whole{Key: key, Unseen: true}, instead of returning untouched. Then, for the next real frame under that key, stamp the buttons with `at` rather than zero time. Keep the zero stamp only when no frame under this key has said the card was off the screen.

Add a core test: card open, a role change while the frame is not drawn, then a frame with all buttons whole at t2. A Tab and a press within ArmDelay of t2 must be refused, and must be accepted after ArmDelay.
