Filed from phase P1.

Kind: minor. Lens: architecture. File: src/relay/workspace.clj.

cards-changed now calls pages-wire (full arrangement) on every notification check for every subscriber. This is cheap today but is repeated work, and the (let ...) is nested inside the when-let with the wire-building logic mixed in. Fix: Optional: compute the pages once per state in the hub and pass them in, and flatten the let.
