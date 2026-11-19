Filed from phase P2f (2026-11-19). Kind: experience. From phase P2f.
This is an experience goal of the plan that a review found missed (E4).

Experience goal missed: E4 Newcomer goes from install to first conversation without writing a file, typing a shell command for a key, or reading the README. Evidence: relay-tui -- relay acp on an empty data dir exits with 'handshake: acp: transport read failed: EOF' plus 'has no relay.edn. Run `relay init`'. The error shows only after the TUI closes. `relay init` is an interactive prompt that worked, but it asks for a time zone, provider, model, effort, a key command, pushes and a webtool path. It ends by printing a whole commented relay.edn and 'Write it? [y/N]'. The Brave key step tells the user to run a security shell command. The key was already in the keychain here, so I could not judge a true newcomer. P4 first run in the app has not landed, so this is expected.

## Seen again

- 2026-11-19 (P5a, a role that works on your files, decision 14): E4 newcomer goes from install to first conversation without a file, a shell key command, or the README. Kind: experience (experience goal E4 missed). Evidence: the journey needs a hand-written relay.edn, a shell script, `relay add`, `house build` and `house up`, and clojure_eval snippets piped through jq. It uses a placeholder API key command and a nonexistent harness binary, so no conversation can happen. The finance role is not reachable by a newcomer.

## Triage (2026-11-19, after P2f)

Placed now (P1): kind experience, E4 missed. It is P4's done condition (first run in the app), not new scope. Close it with P4, with relay#341 and #342 folded in.
