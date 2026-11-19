Filed from phase P2f (2026-11-19). Kind: stumble. From phase P2f.

relay init has seven or more prompts, jargon (effort, provider, 'Command that prints the API key'), and a long commented config dump before 'Write it? [y/N]'. Enter-for-default works, but the web-search step tells the user to run a security shell command.

## Triage (2026-11-19, after P2f)

Placed later (P2). P4 moves first run into the app and stores the key in the keychain itself (E4), which removes the shell step and most prompts. Fold into P4 with relay#339.
