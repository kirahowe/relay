Kind: stumble. Came from phase P2c.

`relay status` still prints 'The tick has never run, so no role is woken. Start the relay service: brew services start relay', which is alarming wording for a staging run.

## Triage after P2c (2026-11-18, product)

Later. Only a staging run hits it, in the relay CLI rather than relay-tui. It advises brew services on a staging run, so word it from the data directory in use. Kira's staging playground makes it worth doing eventually.
