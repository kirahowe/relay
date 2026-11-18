Kind: deferred. Came from phase P2c.

`Printed`, `TerminalReady`, `State.Printed` and `Transcript.Open` are single-mode scrollback leftovers still in core (exported, so staticcheck does not flag them); removing them is a further cleanup.
