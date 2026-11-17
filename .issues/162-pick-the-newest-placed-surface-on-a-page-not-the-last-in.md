Filed from phase P1.

Kind: minor. Lens: correctness. File: src/relay/places.clj.

The arrangement docstring says that when a page has several live surfaces, the newest placed one is shown. The code uses take-last on the order of entries on the page, and that is position order, not time order. Case: card 1 is on page A and is archived. Card 2 is placed on A with to=0, so its entry goes before card 1's. Card 1 is then restored. take-last now shows card 1 on the page and sends card 2, the newer one, to the board. Nothing is lost, because card 2 stays visible on the board, but the result does not match the documented rule. Fix: Pick the entry with the highest placing seq: record :seq on each entry in `added` and choose max-key :seq among the live ones. Or change the docstring to say "the last in the page's order". Add a case with `to` 0 to a-restored-card-does-not-share-a-page.
