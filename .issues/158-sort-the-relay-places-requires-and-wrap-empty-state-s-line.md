Filed from phase P1.

Kind: minor. Lens: architecture. File: src/relay/core.clj, src/relay/tools.clj.

The new `relay.places` require is out of alphabetical order, placed before relay.config or relay.clock. empty-state also got :places appended onto an already long line. Fix: Sort the requires, and put :places on its own line in empty-state.
