# Clear the refused-key problem when the next key is typed

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p4/internal/core/setup.go

Report:
A refused answer's problem stays on screen while the next attempt is typed. After 'Anthropic did not accept that key', pasting a new key shows the dots under the old red error until Enter.

Fix: Clear Screen.Problem on the first SetupType or SetupBackspace after a screen loads.

## Triage after P4 (2026-11-20, product)

Later (P2). The old red error stays while a new key is pasted. Key-screen batch with #440, #467, #470.
