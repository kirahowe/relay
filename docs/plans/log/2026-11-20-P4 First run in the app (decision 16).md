# P4: first run in the app (decision 16)

Date: 2026-11-20. Closes relay#339 (E4), and folds in relay#341 and relay#342.

## What changed

- Bare `relay` with no setup opens relay-tui on relay's own first-run
  screens. `relay acp` with no setup speaks them too, which is what the
  client runs, so a direct `relay-tui -- relay acp` on an empty directory
  shows the screens instead of an EOF handshake error (relay#341).
- Two questions: the Anthropic API key, and where to keep the data (an Enter
  takes the suggestion). A third screen offers the background service when
  brew is there and relay writes the config file. The time zone comes from
  the Mac and the model from relay's default. Nothing about the web,
  calendar, mail or files is asked, and no scout is added.
- `relay.firstrun` is the pure half: the situation (what exists), the steps,
  every question's words, the checks, the files to write, and `home`.
  `relay.firstrun-run` is the shell: the ACP loop, the keychain, the key
  check, the file writes and `brew services`, each behind an entry of an env
  map, with a stand-in env for tests. `_relay/setup` and `_relay/setup/answer`
  carry it, so relay-tui only draws a screen and sends an answer.
- The key is checked with a request that lists models (free, one address,
  no redirects), then stored with `security -i`, which takes the command on
  stdin, so the key is never in a process's arguments. It is read back to
  be sure. It lives only inside one effect: no state, screen, problem text,
  file, log or trace holds it.
- Files are written create-only (`CREATE_NEW`), config.edn last, so a run
  that stops half way leaves nothing pointing at half a setup.
- The first screen of a new setup is only the conversation: `_relay/roles`
  now carries `home` (`alone`, `welcome`). relay says `alone` when the
  steward is the only role with at most one conversation, nothing on the
  board and no page. The welcome is `resources/welcome.txt`, shown until the
  first turn. relay-tui draws no sidebar and no frame then, starts with the
  keys in the prompt, and shows the sidebar the first time relay says
  otherwise, for good.
- `relay init` stays for scripted setups. `--config-file` and
  `--setup-stand-ins` are for relay's own tests, like `--socket`; stand-ins
  insist on a config file of their own, so a stand-in run cannot touch the
  per-user config.

## Judgment calls

- An existing `~/.config/relay/config.edn` is never rewritten, not even to
  add a key. When it names a data directory with no `relay.edn`, first run
  sets that directory up, asks no folder question and leaves the file
  alone. When it names no data directory, or does not read, relay stops
  with a notice and changes nothing. A directory that has a `relay.edn` is
  never set up again, and a folder with other files in it is refused.
- `relay --data <dir>` on a directory with no `relay.edn` runs first run for
  that directory only: no config file written, and no service offered, since
  the service finds the data directory through the config file.
- The model check is a models-list request, not a completion: it proves the
  key authenticates without spending anything.
- No pushes are set up (`:messages` has no channels). Messages show in the
  client. Turning on a push is for the settings phase.
- The first screen starts with the keys typing in the prompt. Everything on
  it is the prompt, so a first letter goes to the steward. After a first
  turn the conversation is a full-width framed box with no sidebar until
  relay says there is something to list.
- The service question starts on "No". A yes is a choice, never an Enter on
  a default.
- Homebrew caveats: none live in this repository (the tap's formula holds
  them), so there is nothing to change here. The README's Setup now starts
  with `relay`.

## Left for later

- The service offer "again in settings" is P5's.
- A role-built page can still be titled "relay · first run" in the main
  area. It cannot reach the first-run screen, which exists only before a hub
  does, and the first-run frame is drawn by the client, never by a role.
