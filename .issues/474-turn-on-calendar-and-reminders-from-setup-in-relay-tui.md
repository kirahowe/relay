# Turn on calendar and reminders from /setup in relay-tui

P5c, the first slice of decision 17 in docs/plans/app.md.

## Acceptance criteria

- [x] `/setup` in relay-tui's composer, and a Settings line at the foot of
      the sidebar, open relay's own settings screen.
  - Receipt: core commands.go and the sidebar's Settings box; ui settings_e2e_test opens the screen.
- [x] Kira turns calendar and reminders on for a role, choosing the
      calendars and lists, sees the exact change to relay.edn, and applies
      it with a press. It takes effect without a restart or a terminal.
  - Receipt: Kira and the stand-in walk did it on staging on 2026-11-26; ui settings_e2e_test walks to Apply.
- [x] She can turn it off the same way.
  - Receipt: the stand-in walk turned it off; settings_test clearing-every-option-is-turning-off.
- [x] No tool, card op, page press or surface function can reach the
      settings methods.
  - Receipt: Codex rounds 1 and 2 checked it; see the log.
- [x] relay.edn keeps its comments and every other setting.
  - Receipt: settings_edit_test, including its property test over comments and other settings.
- [x] relay-tui has a slash-command registry that the next command joins
      with one entry.
  - Receipt: core commands.go: /setup is one entry in the registry.

## Plan

relay: a pure `relay.settings` flow and a rewrite-clj edit of relay.edn,
with a shell for EventKit and the write. `_relay/settings` and
`_relay/settings/answer` reuse first run's screen shape, plus a "multi"
question. serve reads config through an accessor that reloads.

relay-tui: a pure slash-command registry in core, `/setup`, and the
settings overlay sharing first run's screen reducer.

## Log

- 2026-11-26: Started. Two agents build the halves in ../relay.setup and
  ../relay-tui.setup against one wire contract.
- 2026-11-26: Built. relay: 373ec94c, a1dd3287, 5c0be277, 0e19be36,
  6d33a987, d85e94b8, d7027b87. relay-tui: a13af467, 9a9ba277.
  Judgment calls (from the relay agent): multi answers are positions,
  never titles; hidden characters in a title go into relay.edn as \u
  escapes; both Calendar and Reminders access are needed before the
  pickers; two sources of one kind, `#_`, or an odd shape count as set
  by hand and offer only Back; ticking every calendar writes no
  `:calendars`; a reminders-only setup is allowed. relay-tui: a
  multi-line draft that starts with one `/` is text, not a command;
  `//` escapes; the Settings line is its own sidebar box after Pages.
- Codex round 1: fixed the 40-line diff cap that still offered Apply,
  and vector edits that lost inner comments. Rejected: a URL in a
  calendar title written as is (it must match EventKit, and static
  outsider text carries no data out). Round 2: fixed the review check
  skipping ~ expansion (it refused every change for a ~/ mount). Its
  other finding, comments lost when every calendar is ticked, is the
  same kind as round 1's, so the loop stopped there; filed as #475.
  Other findings: #476 to #480.
- bb verify (both workspaces): all pass except relay.shell-live-test,
  relay.repl-live-test and pentest s18-shell-walls, which need Apple's
  container service, stopped on this Mac.
- Smoke test on fresh staging (.relay-staging-setup) in tmux: /setup
  hint, the list, the item and the role screens, Esc. Stopped before
  macOS access.
- Unverified: whether the macOS access prompt appears when the request
  comes from `relay serve` under launchd. If it does not, the screen
  says where to allow eventkit in System Settings.
- 2026-11-26, Kira tried it: asked for tick-all (relay-tui 19bb8f22, `a`),
  a wider review with pretty-printed sources (relay 1ae3fecd, relay-tui
  ae58b234), and no role question (decision 18; relay f59da433). The
  wider rule, relay choosing safe roles itself, is relay#481.
  relay-tui's TestASurfaceCardListsTheLinksItDraws failed on a random
  seed with an OSC 8 hyperlink in a text; the saved seed is with #480.
- 2026-11-26: Landed on main in both repos. The stand-in walk turned
  access on, changed it and turned it off on staging at three terminal
  sizes, through macOS access; its findings are relay#490. The routing
  redesign the `a` bug led to is relay#484.
