Filed from phase P1.

Kind: minor. Lens: correctness. File: src/relay/places.clj.

In decide "place", if the card already has an entry on the page but is not the one shown there (another live surface won the page after a restore), the call returns nil, which means no change. The card stays on the board, but the role is told it is already on that page. Fix: In the `(some #(= card (:card %)) mine)` branch, check whether another live entry on the page outranks this card. If one does, refuse with the one-screen conflict message instead of answering no change.
