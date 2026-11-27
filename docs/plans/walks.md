# Walks: what Kira checks by hand, checked by the gate

Status: ACTIVE (started 2026-11-26). This file is the single source of truth
for the agents that build it, so read it whole before touching code. When
reality disagrees with it, update it and write a log entry under
`docs/plans/log/`.

## Goal

Kira stops being the only one who tries each change. An agent uses relay the
way she would, through the real binaries in a real terminal, and what it did
is kept as a walk: a script the gate runs on every change from then on. When
she does find something by hand, it comes back fixed with a walk that failed
before the fix. Over time the manual steps she does today (trying each
slice, the phone and Relay.app checklists) shrink to what only a person can
judge.

`relay-tui/walks/paste.sh` (2026-11-26) is the first walk and the pattern.
An agent wrote it from the README without reading the code. It drives the
built relay-tui in tmux against the fake hub with real bracketed pastes and
checks the screen and what the hub received. It passes on the paste work
and fails every check on the commit before it.

## First slice

Phases: P1, P2. Kira runs `bb verify` in relay. A new `walks` step runs
relay-tui's paste walk on the shared driver, and one walk through the whole
stack: relay-tui on a real relay with throwaway staging data, agentloop
answering through relay's mock Anthropic. In that walk she (the script)
opens a role, sends a message holding a long paste, and sees the mock's
reply. The step checks the screen and that the model got the pasted text
in full. When a walk fails, the table names it, and the output shows the
step, the screen and the log lines.

Status: not landed.

## Experience goals

- E1 Kira runs one command she already runs (`bb verify`), and the walks run
  with everything else. A failure shows which step failed, the screen at
  that moment and the log lines that matter, without rerunning anything.
- E2 An agent that has not read the driver's code writes a new walk from the
  driver's README alone, and it passes on the first or second try.
- E3 When Kira reports a problem she found by hand, the fix comes with a
  walk step that fails on the commit before the fix.
- E4 Walks do not flake: twenty runs in a row pass.

## Non-goals

- Pixel or colour checks, PNG snapshots. If they are wanted later, adopt
  tuiwright rather than grow the driver.
- The phone, Relay.app and macOS permission dialogs in the first slice. P4
  lists them and says which can be automated.
- Live model calls. Walks use the fake hub or the mock Anthropic; the live
  evals stay where they are.

## Locked decisions (Kira, 2026-11-26)

1. **First slice**: one full-stack journey (relay-tui, real relay on
   throwaway staging data, agentloop, mock Anthropic) plus the paste walk.
   No more fake-hub walks until the slice has landed.
2. **Home**: the driver and the walk format live in factory
   (`skill/bb/walk.clj`), shared by every project, so the dogfood lens and
   the experience walk can save what they did as walks.
3. **Rule**: every `try_it` handed to Kira comes with a walk that does the
   same steps. Every problem she finds by hand becomes a failing walk step
   before it is fixed. The experience walk saves its steps as walks. This
   goes into factory's `docs/process.md` and relay's `AGENTS.md`.
4. **Gate**: `make check` and `bb verify` run every walk while the total
   stays under 2 minutes. A walk over budget moves to a nightly run with
   the reason recorded; it is never just dropped.
5. **Driver dependency**: relay and relay-tui load the driver from a sibling
   `../factory` checkout, as `bb verify` already needs `../relay-tui` and
   `../agentloop`. A missing driver fails the walk step loudly and never
   skips it. `make test` in relay-tui does not need it.
6. **Prior art** (coordinator, 2026-11-26): tmux driven from Babashka, as
   factory's kit already is. tuiwright (Python, PTY plus emulator) was the
   closest alternative; testty is Rust, @microsoft/tui-test has not been
   published in two years. No new runtime, and tmux is what agents already
   drive in the dogfood lens.

## The walk format

A walk is an EDN file: what to build and write, what to start, and a list
of checks, each a run of steps. The driver runs the program in its own tmux
server (`tmux -L walk-<pid>`) in a temp directory, and removes both at the
end.

```clojure
{:walk "paste"
 :size [120 40]
 :build [["go" "build" "-o" "{tmp}/relay-tui" "./cmd/relay-tui"]]
 :files {"hub.json" "{\"roles\": ...}"}
 :start ["{tmp}/relay-tui" "--open" "dev" "--state-dir" "{tmp}/state"
         "--" "{tmp}/fakehub" "-log" "{tmp}/hub.log" "{tmp}/hub.json"]
 :ready [{:see "hello from dev"} {:keys ["i"]} {:see "TYPING"}]
 :checks
 [{:check "a" :doc "a one-line paste goes in as typed text"
   :steps [{:paste "one short line"}
           {:see "› one short line"}
           {:keys ["Enter"]}
           {:line {:file "hub.log" :prefix "prompt " :json "one short line"}}]}]}
```

Steps: `:type` (literal text), `:keys` (tmux key names), `:paste` (a
bracketed paste, `:breaks` `:lf`, `:cr` or `:crlf`), `:see` and `:gone`
(text on screen, waited for with a timeout), `:line` (the next new line in
a file with a prefix, compared with a string or a JSON string). `{tmp}` and
`{root}` are filled in everywhere. A failed step fails its check, and the
driver goes on to the next check. Every failure prints the step, the screen
and the tail of each file named in the walk. The walk exits 0 only if every
check passed. A walk whose setup cannot run (no tmux, no driver, a build
that fails) fails.

P1 (2026-11-27) added what the paste walk needed: `:re`, `:count` and
`:now` on `:see` and `:gone`, `:below` at walk, check or step level, walk
`:vars` (which may use only `{tmp}` and `{root}`), `:dirs`, and `:json`
reading from the line's first `"`. There is one `:line` cursor per file, so
two `:line` steps on one file also check their order. factory's
`skill/bb/WALKS.md` is the reference for the format from here on.

relay's full-stack walk needs a mock model running in the same process, so
the driver is also a library: relay's `bb walk` task starts the mock and the
staging data, then hands the driver a walk with the paths filled in.

## Constraints every agent follows

- relay's `AGENTS.md` applies: never `~/Sync/relay` or `~/.config/relay`,
  explicit `--data` on every relay command, staging data in a temp dir.
- Own tmux server only (`tmux -L` with a unique name). Never the default
  server, which is Kira's. Clean up with `kill-server` on your own socket.
- No fixed sleeps: poll with a timeout. No fixed ports: the mock takes a
  free port the OS gives it.
- Kill only processes you started, by the PID you saved.

## Invariants

- I1 No silent pass: a walk fails when any step fails, when setup fails, or
  when the driver or tmux is missing.
- I2 Isolation: a walk touches only its tmux socket and its temp dir, and
  leaves neither behind, whether it passes, fails or is interrupted.
- I3 Every new walk has a recorded break: it fails on the commit before the
  change it covers, or on a deliberate break of the behaviour it checks.
- I4 The driver's pure parts (filling in `{tmp}`, reading the format,
  matching new log lines) have property tests.

## Phases

### P1 — The driver, and the paste walk on it
- `skill/bb/walk.clj` in factory, with its README section and tests.
- relay-tui's `walks/paste.sh` becomes `walks/paste.edn`; `make walk` runs
  every walk through `../factory`. The checks and the break stay the same.
- Done when relay-tui's `make check` runs the paste walk through the driver
  and it fails on main before the paste work.

### P2 — The full-stack walk and the `walks` step
- relay's `bb walk`: staging data in a temp dir, the mock Anthropic on a free
  port logging what it receives, relay-tui from `../relay-tui` on `relay acp`.
  One journey: open a role, send a message with a long paste, see the reply.
- A `walks` step in `bb verify` running relay-tui's walks and relay's, with
  the 2-minute budget. VERIFY.md says what it shows.
- Done when Kira runs `bb verify --only walks` and sees both pass, and a
  break in the paste path makes the full-stack walk fail.

### P3 — The rule, in the process
- Decision 3 written into factory's `docs/process.md` and relay's
  `AGENTS.md`. The phase loop's dogfood lens returns a walk file with
  `try_it`; `experience.js` saves its steps as walks.

### P4 — The manual list
- Every check Kira still does by hand (relay#66's phone checklist,
  Relay.app, permissions), each marked: a walk now, a walk later, or only a
  person can judge it.

## Log

One file per entry under `docs/plans/log/` (`YYYY-MM-DD-walks-<phase>.md`).
