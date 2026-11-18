Kind: decision. Came from phase P2c.

relay-tui's saved-view file still has an `items` field (`core.View.Items`, `viewfile`), now always false. I kept it to avoid a file-format change; removing it is a small follow-up if she wants no compatibility shim at all.
