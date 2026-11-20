# Keep the typed key after a busy or failed key check

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay.p4/src/relay/firstrun_run.clj

Report:
When the key check gets a status other than 200/401/403 (429, 529, 5xx), relay says 'Press Enter to try again in a moment.' relay-tui clears the typed key when the screen comes back, so pressing Enter sends an empty answer and gets 'Paste your API key here.' Reproduced through firstrun-run/answer with a check-key that returns 529.

Fix: Change the copy to 'Paste the key again in a moment.' (as the network-error message already does), or keep the key for one retry inside relay's effect state.

## Triage after P4 (2026-11-20, product)

Later (P2). On a busy API, Enter after the retry line sends an empty key. The copy change is enough. Take it with the other key-screen items (#442, #467, #470).
