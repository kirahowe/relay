# Stop the pane going blank after relay is ready

Filed from phase P4 First run in the app (decision 16).

Kind: stumble.

Report:
After 'relay is ready' and Enter, the first-run process ended and the pane went blank. A second launch was needed to reach the conversation. The task's command list also relaunches, so this may be stand-in behaviour. A real newcomer who typed `relay` would be dropped back to the shell with no 'now run relay again' line, so it needs checking against the real flow.

## Triage after P4 (2026-11-20, product)

Now (P1). E4: if bare relay ends after 'relay is ready' and drops a newcomer back at the shell, the journey from brew install to the first conversation breaks at its last step. Check it in the real flow first (the walk ran from a command list that relaunches). If only the stand-in does it, close it with that note.

## Checked against the real flow (2026-11-20)

Only the walk's command list does this. The walk ran `relay-tui -- relay acp` directly, and that process ends when first run does. Bare `relay` (cli.clj `first-run-dashboard!`) opens the dashboard as soon as first run ends with relay set up. The test `bare-relay-runs-the-client-on-first-run-and-opens-the-dashboard-once-setup-is-done` covers that path. No change needed.
