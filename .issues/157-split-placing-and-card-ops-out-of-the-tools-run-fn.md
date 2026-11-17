Filed from phase P1.

Kind: minor. Lens: architecture. File: src/relay/tools.clj.

card_op :run now branches on placing? in three places, with a long one-line case for the confirmation text and a `when-not placing?` wrapped around the unchanged-lookup. Placement confirmation text lives in the tools shell instead of next to cards/confirmation, and the case has no default. Fix: Add a places/confirmation (pure) beside places/decide and call it from card_op. Split placing and card ops into two small helpers so the run fn stays flat, and wrap the long lines.
