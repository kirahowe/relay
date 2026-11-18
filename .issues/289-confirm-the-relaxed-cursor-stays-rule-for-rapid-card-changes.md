Kind: decision. Came from phase P2c.

The cursor-stays rule is relaxed from 'any change to the components sends the cursor to the title' to 'it stays when everything down to the focused box is unchanged'. Two existing rapid properties asserted the old rule; I updated their oracle (`sameThrough` in board_test.go). Confirm this is the intended trade-off, or require the exact same component set instead.
