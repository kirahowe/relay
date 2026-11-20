Filed from phase P2f (2026-11-19). Kind: stumble. From phase P2f.

relay init has seven or more prompts, jargon (effort, provider, 'Command that prints the API key'), and a long commented config dump before 'Write it? [y/N]'. Enter-for-default works, but the web-search step tells the user to run a security shell command.

## Seen again

- 2026-11-19 (P5a, a role that works on your files, decision 14): The one-time setup was heavy. It needed the container service, a built image, a hand-written config and a manual jq pipeline. A newcomer could not do this without the script.


- 2026-11-20 (P4 First run in the app, decision 16): relay init is not shortened (#342). Newcomers no longer go through it, so it stays as the scripted path. Kind: deferred.

## Triage (2026-11-19, after P2f)

Placed later (P2). P4 moves first run into the app and stores the key in the keychain itself (E4), which removes the shell step and most prompts. Fold into P4 with relay#339.
