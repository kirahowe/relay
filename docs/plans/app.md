# The app takes shape: relay builds the screens you need, knows what it knows, and sets itself up

Status: ACTIVE (started 2026-11-17). A main session dispatches implementer and
reviewer agents phase by phase with factory's phase-loop workflow. This file is
the single source of truth for those agents, so read it whole before touching
code. When reality disagrees with it, update it and write a log entry. Do not
drift.

## Goal

Kira tells relay what she wants in her own words, and the app takes shape
around her. Ask the steward to keep track of grant applications and a Grants
page appears in the sidebar, with a form she fills in and a list the steward
keeps current. The steward uses what relay already knows, so she never tells it
the same thing twice. A newcomer goes from `brew install` to talking with the
steward without editing a file. Turning on mail or the web happens in the app:
the steward may suggest it, relay shows exactly what will change, and Kira's
press makes the change.

The board stops being the whole UI. It becomes one page among the pages the
agent builds, and later the agent may compose wherever a screen makes sense.

## First slice

Phases: P1, P2. Kira says "help me keep track of grant applications" in
relay-tui. The steward builds a Grants page that is listed in the sidebar under
PAGES and drawn in the main area at full width. The page has a form (a text box,
a choice, a button). Kira fills it in with the keyboard and presses the button.
The steward gets what she entered, records it, and the page's list shows the new
entry. Crude is fine: one place (a page), two new input components, and
relay-tui only.

Status: landed 2026-11-18 (relay pqmnkzwy, relay-tui xswwvzxx). Kira tried it
and it worked end to end. Her notes: moving around is not intuitive (Tab is
the only way between form fields, space cycles a choice, the Pages box can't
be reached with hjkl), the chat should stay on screen so she can shape the
page while using it, and the right pane has lost its purpose. P2b answers
them (decision 9). A press still waits up to a minute for the steward
(relay#235, #236).

## Experience goals

- E1 Kira asks for something in her own words, without naming a page, surface
  or card. Within the steward's reply, a page she can open from the sidebar
  exists for it.
- E2 She fills in and submits a form on a page with the keyboard alone. After
  the steward's turn the page shows what she entered, and she never retypes it
  in the chat.
- E3 The steward uses what relay already knows (an earlier memo's outcome, an
  older journal entry, a doc) without being told again, and says where it came
  from.
- E4 A newcomer goes from `brew install` to a first conversation with the
  steward without writing a file, typing a shell command for a key, or reading
  the README.
- E5 Turning a feature on (mail, the web, a calendar) happens in the app. Kira
  sees exactly what will change before it does, and it takes effect without a
  restart.
- E6 Nothing a role builds can look like relay's own screens (settings, first
  run, consent). Kira can always tell which is which.
- E7 Moving around relay-tui feels familiar. The arrows always work, hjkl move
  whenever she is not typing, Enter goes into something and Esc steps back out,
  Space ticks a box or chooses an option, and Tab is never the only way to
  reach anything.
- E8 She shapes a page while using it. From the chat under the page she asks
  its owner for another field, and after the owner's turn the form has it and
  what she already entered on the page is still there.

## Non-goals

- relay-macos. It pauses until the design settles (decision 6).
- A web client (relay#56), phone clients, and packaging relay for other people
  (relay#137, #115, #116), beyond first run on one Mac.
- A knowledge graph, embeddings or a new store, until the measurement in P3
  calls for one (decision 4).
- The parked hardening backlog: the P3 bugs and chores in the tracker that no
  phase here touches. Triage places them "later".
- Roles writing config. They may propose; only Kira applies (decision 3).

## Locked decisions (Kira, 2026-11-17)

1. **First slice: pages with forms.** P1 and P2 above land first. Recall (P3)
   may run alongside them as an off-slice phase, because Kira does not see it
   directly and it sets the measurement baseline the rest needs.
2. **Placement is data, and the agent chooses it.** A surface can be placed.
   The first place is a page: listed in the sidebar and drawn in the main area.
   The arrangement lives in relay's log, so every client draws the same app.
   The agent places, and Kira can reorder or remove. Kira wants a hybrid: the
   sidebar used for more things, and the agent free to compose anywhere it makes
   sense (the home screen, inline in a conversation as in relay#111, the
   sidebar). Build the placement model so that a new place is a new value, not
   a redesign. Places after "page" come in P6.
3. **Settings: the steward proposes, Kira applies.** relay draws settings and
   first-run screens itself, in the client's own frame, marked as relay's, the
   way relay#79's consent pager is. They are never a role-built surface. A role
   may propose a settings change. relay shows the exact change, and only
   Kira's press on relay's own screen applies it. No tool, card op, button
   press or surface function can write config. relay#98's rule stands: a press
   on a role-built button never changes config, and `role_add` is unchanged.
4. **Recall starts simple.** A `recall` tool and a few top hits in each wake
   prompt, ranked by the existing BM25 search over what relay already keeps:
   closed memos with their outcomes, journals, docs and facts. Every hit
   carries its labels and sources. Kira's reason: research suggests more
   complexity does not reliably give better results. Add a graph, embeddings
   or another store only when the recall cases show misses that BM25 cannot
   fix, such as paraphrases with no shared stem while citation cases pass.
5. **Measure at every phase end.** The eval suite plus the new recall cases
   runs live on Haiku at the end of every phase, compared automatically with
   the last baseline (a new `bb eval --compare`). Opus runs occasionally. There
   is no scheduled job.
6. **relay-tui only.** Every slice lands in relay-tui. relay-macos is paused
   and catches up later.
7. **What blocks a phase: guarantees and papercuts.** A phase blocks only on a
   threat-model guarantee (private data exposed, acting as Kira, egress, data
   loss), a broken slice, or a UX papercut Kira would hit trying the phase. One
   fix round. Everything else is filed to the inbox, and triage places it
   "later" by default.
8. **Autonomy and budget.** Verified, reviewed work lands on `main` in each
   repo. Never push, deploy, or touch `~/Sync/relay`, `~/.config/relay`, the
   brew service or launchd. Live evals and dogfood runs share a $25 cap for
   the initiative, at up to about $2 a task without asking. Use the
   `relay-anthropic` keychain key.
9. **Navigation and layout (Kira, 2026-11-18, after trying the slice).**
   relay-tui follows familiar TUI conventions (lazygit, yazi, aerc, huh,
   posting, WAI-ARIA's keyboard patterns) rather than its own.
   - Two levels. While moving, hjkl and the arrows move between boxes by
     position (Roles, Pages, the open page or conversation, the chat). Enter
     goes into a box. Inside, j/k and the arrows move through its items, g/G
     and Home/End jump to the ends, and Esc steps back out. Tab and shift+tab
     also move but are never the only way.
   - Enter opens, presses, or starts typing in a text field. Landing on a
     field never starts typing. While typing, every letter types, Enter saves
     the field and moves to the next, Tab moves on, and Esc stops typing.
   - Space ticks a box or chooses the highlighted option. It never cycles or
     scrolls. A single choice is a vertical list with (•) and ( ): moving the
     highlight never changes the choice.
   - Esc means one thing everywhere: back one level. Ctrl+C interrupts. `i`
     goes to the chat from anywhere, and PgUp/PgDn scroll the conversation
     while typing.
   - The chat stays on screen under an open page: the owner's latest reply and
     the input. What she types there goes to the page's owner. Enter on the
     chat box or PgUp opens the whole conversation.
   - The right pane goes. The board is a page in the sidebar. A reply's cited
     references show under that reply in the conversation, and Enter on one
     opens it.
   - relay-tui is strictly presentation and navigation. relay's primitives,
     data model and engine power every client (relay-tui now, relay-macos
     and an iOS app later), and each builds its own UI on the same ones. So
     relay-tui's key handling only turns
     a key into an intent (move, go in, back, tick, choose, type, press, send).
     Pure client state applies the intent. Decisions about data belong to
     relay and its protocol, so every client gets the same answers. That
     covers who owns a page, where a message from under a page goes, what a
     press sends, and what happens to a form after a press. A client never
     works these out from what is on its screen, and nothing in relay knows
     about keys.
   - relay-tui began as acp-tui, and the principle stands. It speaks ACP plus
     relay's small `_relay/` extensions. Those extensions carry data and
     relay's answers, not relay's internals, so a new client implements each
     once and never copies relay logic that would drift. relay-tui need not
     be a generic ACP client, but it must not couple to relay's engine. The
     experience should be as alike as each platform reasonably allows across
     relay-tui and the native apps: the same pages, forms, flows and words.

10. **After P2b (Kira, 2026-11-18).** Her answers to P2b's triage:
    - Enter that saves a text field moves to the next control, and when that
      is a text field it opens for typing, so a form fills in one go.
      Landing on a field with j/k still never starts typing (relay#271).
    - Enter on a role opens its conversation without typing. Enter again, or
      `i`, starts typing (relay#261).
    - A press is one relay step: relay records the values, clears the form,
      tells every client the press was sent and to whom, and wakes the owner
      at once. The steward never clears a form (relay#268, #230, #235, #236).
    - relay-tui drops single-agent mode. It is a client of relay's hub only:
      one layout and one keymap (relay#270).
    - The board's owner is the main role, sent by relay like any page's
      owner, so the chat sits under the board too (relay#258).
    - h and left do not step out of a page. Esc is the way out (relay#260).
    - Space on a control scrolled out of view brings it into view without
      acting. That is the one exception to "Space never scrolls" (relay#259).
    - Replies never name card kinds such as tracker, checklist or note. A
      reply names the page by its sidebar title and says in plain words what
      is on it (relay#205).

11. **After P2d (Kira, 2026-11-18).** Her answers to P2d's triage:
    - A button's wait (relay#98) follows only a role's change to its card.
      relay sends each card a second number that only a role's or a
      component's change bumps, and clients time the wait and Seen from it.
      Her own saves and the clearing after a press never start the wait
      (relay#306, option 1).
    - The board's a, A, e and E go. Each list gets a "+ add item" line, and
      Enter on an item or a title edits it. No letter opens an editor or gets
      one ready (relay#302).

12. **Frames and the chat (Kira, 2026-11-19).** From the mock at
    claude.ai/code/artifact/b126685b-42f4-4a92-b476-6000bc036ca9:
    - The box with the keys, moving or typing, has a double frame in the
      accent colour and a bold title. Every other box has a faint rounded
      frame. There is no heavy frame. (Kira, after trying P2f: the double
      frame made focus plain to see. This replaces "rounded everywhere".)
      The mode line still says when you are typing.
    - The input has room around it: a blank line between the reply and the
      prompt, and padding in its block wherever the height allows.

13. **A page and its chat together (Kira, 2026-11-19).**
    - The focused frame is double lines with rounded corners (╭═╮ ║ ╰═╯).
      Kira saw it in her terminal and chose it over the square double frame.
    - A page she opened stays on screen while she chats with its owner.
      Enter on the chat box, `i`, typing and PgUp never close the page or
      swap in the whole conversation.
    - The chat under a page is stacked below it, never side by side (Kira:
      side by side would be jarring). It shows the owner's whole latest
      reply and the input, capped at about a third of the height. A longer
      reply scrolls inside the box with PgUp and PgDn. Its size follows the
      reply's length, never whether she is typing, so the page doesn't jump.
    - Choosing a role in the Roles sidebar takes the whole main area for
      that role's conversation, and the page closes, as now.
    - Amended after Kira tried it (2026-11-19): under a page the chat is the
      owner's whole conversation, her messages included. Where the main
      area is at least 100 columns it sits at the right of the page, the
      full height (Kira: "maybe side by side would be better after all");
      narrower, it stays under the page. The arrow keys move between them
      as they are drawn, and shift+up and shift+down scroll as pgup does,
      since a Mac laptop has no page keys.
    - A role's conversation has no separate Chat box. The input is the last
      thing in the conversation, drawn in the tinted block a sent message
      has, and the hints sit in the bottom border.
    - Under a page, the chat is the same box made small: up to two lines of
      the owner's latest reply, then the input. It keeps its size when you
      are not typing in it, so the page above never jumps.

14. **A role that edits your files, and the REPL it works in (Kira,
    2026-11-19).**
    - The goal: Kira's agent helps her organize and manage her finances,
      starting with a workbook she already has. In time the agent owns
      the finances and makes whatever artifact fits best, which may be a
      new spreadsheet or a page in relay.
    - A new grant, `:edit [folders]`, separate from `:files`, lets a role
      change what is inside a file. Formats: CSV, xlsx and ODS. Not
      Numbers.
    - Writes need no press. relay's own code writes the file, never the
      model, and keeps the old bytes in the data directory first. The write
      goes in the log, and `relay undo` brings the original back.
    - Roles are split by task, and relay enforces the split (Kira: "a core
      tenet of how this whole system bakes in security"). A role with
      `:edit` never reads outside text: relay refuses the grant for a role
      that has the web, mail, a connection whose tools return outside text,
      or an untrusted shell mount. Its sessions are never contaminated, so
      a write into a trusted folder needs no extra rule. When it needs an
      answer from outside content, it asks another role, and the answer
      comes back the way cleanroom returns one: a typed value, or an id
      for free text that only Kira reads. relay has no role-to-role ask
      yet, so that arrives as its own piece.
    - The data work is done in Clojure, not Python. The shell image carries
      a JDK and noj (tablecloth, tech.ml.dataset and dataset-io, which reads
      xlsx), fetched when the image is built. The role works in a REPL that
      keeps running in the container, through ClojureMCP's REPL tools
      (`clojure_eval`), with the MCP server inside the container walls.
      Tablecloth reads a sheet as values, so the role changes cells through
      Apache POI (xlsx, already in dataset-io) or ODF Toolkit's odfdom (ODS)
      to keep formulas and formatting.
    - The role that owns the finances is its own role (Books, say), not the
      steward, since the steward reads mail and other roles' text. It has a
      shell container and REPL of its own (relay#385). Kira's workbook is
      xlsx. relay keeps a file's bytes, permissions and extended attributes
      exact on a write and an undo, and says when an ACL couldn't be put
      back.
    - The steward may read the finance folder too, read-only, through the
      shared house (Kira, 2026-11-26). It can't change the files and has
      no egress. The one path out is a memo to a public role, which goes
      as written, the same path that already carries mail and notes. If
      that ever matters, the fix is to hold such a memo for Kira's OK
      while the session has read the folder, not to hide the folder.

15. **Many conversations, and what roles do on their own (Kira,
    2026-11-19).** Kira asked her steward for grants; it sent the scout a
    memo, and nothing on screen said what the scout was doing or where.
    - The sidebar lists threads grouped by role. Kira starts as many
      conversations with a role as she likes; choosing a role opens its
      latest. Old conversations don't pile up forever: one with no new turn
      for 14 days retires. It leaves the sidebar but stays in the log,
      since nothing is deleted; a role's retired ones are under "older",
      and opening one brings it back.
    - Work a role does that Kira didn't start (a memo from another role, a
      routine) is a thread too, under the role doing it, saying who asked.
      It is read-only and is called a task ("task: grant search, asked by
      Steward"), never a chat or a conversation, since nobody is talking
      to Kira in it. Its transcript shows what the role
      was given, each search and fetch, and what it sent back.
    - For now every thread is shown, routines included.
    - relay names each thread itself from its opening, as Claude Code
      names a session. A thread from a memo or a routine can start from
      the memo's subject or the routine's name.
    - relay owns the threads (the list, names, retiring); relay-tui only
      shows and navigates them, so the native apps get the same model.

16. **First run (Kira, 2026-11-19).** A newcomer runs `brew install`, then
    `relay`, and everything works from there (E4).
    - `relay` with no data directory opens relay-tui on relay's own
      first-run screen (E6). It asks two things: the Anthropic API key,
      pasted once and stored in the keychain by relay, and where to keep
      the data, with a suggestion Enter accepts. Everything else has a
      default: the time zone from the Mac, the model from relay's default.
      Web, calendar, mail and files are offered later, in the app, when a
      use case needs them.
    - The last step offers to keep relay running in the background, says
      what that means (routines run, chats survive closing relay-tui), and
      on a yes runs `brew services start relay`. A no keeps embedded mode,
      offered again in settings.
    - Then the first screen is just the conversation: no sidebar and no
      boxes, the steward's welcome and a prompt, centred. The sidebar
      appears the first time there is something to put in it (a page, a
      second thread, a helper's task). The welcome's copy is a placeholder
      for now; Kira will refine it.
    - The use cases built out and polished first, in this order of
      setup cost: keep track of something on a page (no connections),
      a morning briefing from the Mac's calendar and reminders, research
      on the web, and finances from a spreadsheet. More capabilities come
      after these feel finished.
    - Web research keeps relay's own webtool, with a Brave Search key the
      app asks for when that use case is first chosen (Kira: better
      security is part of the point, and we have it already). Anthropic's
      server-side web tools were weighed and set aside: webtool strips
      hidden text, never follows a redirect, keeps snapshots and is covered
      offline by the red-team suite.

17. **`/setup` in the app (Kira, 2026-11-26).** Kira wants setup to be
    something a person does for themselves: one place to give roles their
    reminders, mail, folders and more. Roles still never change it on their
    own (decision 3).
    - relay keeps the list of what can be turned on as data: Reminders and
      calendar, the agent's mailbox, mail to you, web search, a folder
      (read, tidy or edit), an MCP service, GitHub, pushes to the phone,
      and running in the background. Each entry says whether it is on,
      what it needs, and which role holds it. relay-tui only draws the
      list.
    - Three operator-only methods: list, check and apply. Check returns
      the exact change to relay.edn and every problem with it, such as an
      `:edit` folder on a role that reads mail. Apply writes the change,
      and serve reloads it without a restart. No tool, card op, press or
      surface function reaches them.
    - relay edits relay.edn in place with rewrite-clj, keeping Kira's
      comments. It writes real keys and leaves the `;;` blocks alone, so
      an existing relay.edn needs no migration.
    - relay-tui opens it two ways: `/setup` typed in the composer, which
      relay-tui handles and never sends to a role, and a Settings line at
      the foot of the sidebar, reachable by keys alone (E7). The screen is
      relay's own frame, like the consent pager (E6). A step that needs
      macOS or a browser (the EventKit prompt, an MCP sign-in) starts
      from it, so nothing needs a terminal.
    - The first item is Reminders and calendar, since the morning briefing
      is next in decision 16's order. Folders (#377) come second.
    - The steward's proposals (it suggests a change and relay opens the
      same screen with it filled in) wait for a later phase, after Kira
      has used `/setup` by hand.

18. **relay decides which role gets access (Kira, 2026-11-26).** Trying
    `/setup`, Kira found she could not tell which role to give her
    calendar and reminders. A person should not need relay's model of
    roles, or its threat model, to turn something on. That is the point
    of building the safety into relay.
    - The person turns on a source or a use: "relay may use my calendar
      and reminders". relay decides which roles get it, from the labels
      and the split by task, and never asks.
    - For now calendar and reminders always go to the main role, the
      steward, which hands work on to the others. `/setup` has no role
      screen. A source that goes to another role moves to the main role
      the next time it is changed, and the review shows that.
    - Next (relay#481): relay works out every role that may safely have
      a kind of access, and gives each what it needs, such as read-only
      calendar access for a helper. Where the safe answer is a role of
      its own, as with an `:edit` folder, relay sets that role up rather
      than asking the person to choose one and then refusing the choice.

19. **Connections, not features (Kira, 2026-11-26).** relay should be
    like opencode, but for personal agents. A person connects what they
    use: folders, CLIs, MCP servers. That differs wildly between people,
    from a well-known service such as GitHub to a one-off local CLI.
    relay builds no feature for one use. The steward builds pages,
    scouts and routines from what is connected. The uses Kira listed
    (relay#137 has them) are examples for walks and evals.
    - A connection is one of three kinds: a folder, a CLI, or an MCP
      server (local over stdio, or remote). An API with neither gets a
      small wrapper, which the steward may write. Turning a wrapper on
      is a connection like any other, behind Kira's press.
    - relay proposes how a connection is classified: what it brings in
      (the operator's own data, which compartment, or outside text) and
      what it can do (read, or change something in a way that can be
      undone). It proposes from the tool's own description, `--help` and
      MCP annotations, which are only a suggestion since the server
      writes them. Kira confirms it in `/setup` (decision 3), and relay
      then decides the roles (decision 18). No tool that acts in the
      world can be turned on.
    - A local CLI runs in the house's container with no network, on a
      copy-on-write view of its folders, so any command is safe to run.
      Its writes come back as a changeset Kira applies or discards. A
      CLI that needs the network waits for relay#488.
    - Where a connection runs is a setting, with the local container as
      its only value for now, so a remote runner later (relay#487) is a
      new value, not a redesign.
    - Runners, the egress proxy, profiles for well-known services, and
      the threat model for other operators belong to relay#137, not to
      this plan.

## Constraints every agent follows

- `AGENTS.md` (relay's, and `~/code/projects/AGENTS.md`): functional core and
  imperative shell, writes through `relay.inbound`, rendering as data, no
  environment variables for config, and README, `resources/AGENTS.md` and
  `spec/relay.allium` updated when behaviour changes.
- The threat model in relay's `AGENTS.md` decides every finding. A
  security-relevant change gets one adversarial review round (a Codex round or
  a fresh agent), and only in-scope defects that break a guarantee are fixed in
  the phase.
- Open standards first. Use A2UI's own components (TextField, ChoicePicker) and
  check A2UI's current spec before adding anything. Build a relay component only
  where primitives cannot do the job.
- Role instructions and eval cases start from what the user says and never
  name a surface, page, catalog or card kind.
- TDD. Property tests for pure code (placement fold, config edits, recall
  ranking with labels). Every bug gets a test that would have caught it.
- Many sessions share this checkout. Work in your own jj workspace, take
  `lockf` around `bb verify`, and file issues from the orchestrator's checkout
  only. Never push. Kill processes only by a PID you started.
- Test only with artificial data and an explicit `--data <dir>` on every relay
  command.

## Verification gate

Tier 1 is `bb test` (factory.edn `:gate`): about 2.5 minutes on 2026-11-17.
The full gate is `bb verify` (relay, agentloop, relay-tui, webtool, pentest).
It runs before a phase is marked ready for review. relay has no `ci-gate.edn`
or `ci-watch` yet, so the full gate is run by hand.

## Invariants (property-test targets)

- I1 Config is Kira's: for every tool in the tool table, every catalog function,
  every card op and every press, no path reaches a settings write. Only the
  operator-only settings method applies a change, and only over the operator's
  connection.
- I2 Placement folds: for any generated sequence of place, move and remove
  events over existing and missing surfaces, the folded arrangement names only
  live surfaces, each at most once per place, and folding is deterministic.
- I3 Recall keeps labels: for any generated store and query, every hit carries
  its source item's labels and sources. A wake's labels include the union of
  the hits injected into its prompt, and a public role never receives a hit
  that is not public.
- I4 Form values: a submitted form becomes a memo to the page's owner that
  carries the card's labels and sources (as relay#106 does), and the values
  Kira typed add no outside label.
- I5 Settings edits round-trip: applying a checked change to any valid
  relay.edn yields a file that loads, equals the proposed config, and keeps
  Kira's comments.
- I6 No lost hand edits: apply refuses when relay.edn changed after the change
  was checked.

## Phases

Each phase runs through the phase-loop workflow. User-facing phases pass
`userFacing: true`, and the experience walk follows them.

### P0 Questions for Kira, and the foundation (done 2026-11-17)
- Decisions 1 to 8 above, asked in one sitting.
- Baseline measured below.
- Triage over the inbox, parking hardening per decision 7.

### P1 Pages (slice, part one)
- A placement for surfaces in relay: the log event, the fold, a `place`
  argument for roles, and the protocol field clients read. The board becomes a
  page relay places itself.
- relay-tui: a PAGES section in the sidebar and a page drawn in the main area
  at full width. The existing surface renderer draws it.
- Steward guidance and one eval case, from the user's words.
- Done when Kira asks for something to track and opens the page from the
  sidebar.

### P2 Forms on a page (slice, part two)
- relay#107: TextField and ChoicePicker in the catalog, typing and choosing in
  relay-tui, and a Button whose `event` carries the form's values to the
  page's owner (I4).
- The steward records the entry and updates the page.
- Done when the slice above works end to end with the `try_it` commands.

### P2b Familiar navigation, and the chat under a page
- relay-tui: the layout and keys of decision 9. Remove the right pane; move
  the board and cited references where decision 9 puts them. Draw the chat
  under an open page. One keymap in one place, with the help screen, the
  README and the keymap tests agreeing, and property tests that the arrows
  work in every focus state, that Space never scrolls, that Esc only goes
  back, and that every focusable thing is reachable without Tab.
- relay: steward guidance and one eval case, from the user's words, for
  adding a field to a page that already has entries, keeping what she entered
  (E8).
- Done when Kira can do the grants walk with hjkl, arrows and Enter alone and
  ask for the submission URL and draft files from under the page (E7, E8).
- Landed 2026-11-18 (relay orrmupwm, relay-tui vstmxxvs). The walk met E8 and
  missed E7: after Enter saved a field, the walker's next letters became
  commands, and the focused box was hard to see. P2c follows.

### P2c A press is one step, and typing is never a surprise
- relay#268: relay records a press, clears the form, sends every client the
  press's state (sent, to whom, taken up), and wakes the owner at once, under
  `relay acp` as well as `relay run`. Remove the steward's form clearing from
  its guidance.
- relay#271 with decision 10: typing starts only on Enter on a field, `i`, or
  Enter that saves a field and moves on to another text field. Typing is
  always plain to see, in the box and in the mode line. Enter on a role opens
  it without typing.
- A focused box and a focused control are plain to see, and the hints name
  the box.
- relay#258: the board's owner is the main role.
- relay#270: drop single-agent mode, with its pane and its old keymap and
  their dead code.
- Done when the walk meets E7 and E2 with no wait after a press.
- Landed 2026-11-18 (relay rwktqyqu, relay-tui oquqpkxx). The walk met E2 and
  E7, with papercuts: the press state was out of sight, a stray `e` could
  retitle a page, k off the top of a page left it, and a press just after a
  save did nothing. P2d takes them.

### P2d Papercuts from P2c
- relay#271 widened (no letter ever opens an editor) with #290, #278 and
  #246. j/k never leave a box. relay's press state is drawn next to the
  button. A button that isn't ready yet says so. Fields get a cursor
  (relay#277). The board's owner is passed explicitly (relay#274).
- Landed 2026-11-18 (relay unklqnqy and ytutxsmt, relay-tui utnwzlqn) after
  one fix round and the full verify. A press now shows sent, working and
  done beside its button. The wait after a save and the board's armed
  letters are left for P2e, under decision 11.

### P2e One wait rule, and Enter for every edit
- relay#306 option 1 with decision 11: a per-card rev that only a role's or
  a component's change bumps. Clients arm and keep Seen on it. A property:
  operator-only writes never change it.
- relay#302 with decision 11: "+ add item" lines and Enter to edit replace
  a, A, e and E, which closes #297 and #301 and finishes relay#271 (#290,
  #246, #278).
- relay#239: refuse a blank `--data`. relay#274's two nil callers.
  relay#148: a role's button label holding "] [" draws as one button.
- Done when a press right after saving the last field goes through, and
  the walk meets E2 and E7.
- Landed 2026-11-18 (relay qvuoqozr and wrrynpnu, relay-tui oqyqpkxr) after
  a second run for relay#315: a button arms from since when its whole label
  has been in every drawn frame, so the wait follows only a role's change
  without letting a button press before it is seen. Left for later: the
  phase loop's gate step returning before its run ends (relay#324), and
  buttons clipped sideways in a row (relay#325).


### P2f Frames and the chat (decision 12)
- relay-tui only: rounded frames everywhere with focus by colour and a bold
  title; the input inside the conversation; the small chat box under a
  page. The embedded-chat note moves out of the reply area.
- Done when the goldens match the mock and the walk meets E7 and E8.
- Landed 2026-11-19 (relay-tui pykkwtom, relay xqprulqo). It matches the
  mock on screen. Core still has a separate Chat box on a conversation
  (relay#344, light loop), and the panel cuts its parts after drawing them
  (relay#343, look only). Both finish decision 12. The first look-only
  change under factory's process tiers.

### P2g Finish decision 12 (landed 2026-11-19)
- relay#344: a role's conversation is one box with its input last, in
  core as on screen. relay#343: the conversation panel decides each
  part's room before drawing (relay-tui luvxsmty and tyvxsxyv, relay
  rqplvvrv). The light loop, the first under the process tiers.

### P2h The page and its chat together (decisions 12 and 13)
- Tier: client behaviour (keys and focus), so the light loop.
- The rounded double frame on the box with the keys, room around the
  prompt, and decision 13's chat under a page. Starts after P2g lands,
  since both change the same panels.

### P2i Threads (decision 15)
- Tier: data and wire (relay's roster becomes threads per role), so the
  full loop.
- relay: many conversations per role, threads for memos and routines,
  auto-naming, retiring; relay-tui: the grouped sidebar and a read-only
  thread view.

### P3 Recall and measurement (off-slice, may run beside P1 and P2)
- A `recall` read tool over closed memos with outcomes, journals (the steward
  may read other roles'), docs and facts, with BM25, labels and sources (I3).
- The top few hits for the waking memo go into the wake prompt, cut short and
  with refs, and their labels go into the wake's labels.
- Four to six `:recall` eval cases, each where an earlier scripted wake leaves
  something only in a closed memo, an old journal entry or a doc, plus foils
  (asks Kira again; cites an invented ref).
- `bb eval --compare` against the last baseline's summary.json. relay#90's lost
  regression cases come back first, since the comparison needs a whole suite.

### P4 First run in the app
- relay-tui with no config starts relay's own first-run flow: a data
  directory, the model, and the key pasted once and stored in the keychain by
  relay. relay writes config.edn and relay.edn, adds the steward and the
  scout, and starts the conversation.
- Done when a newcomer on artificial data meets E4.

### P5 Settings in the app
- P5a and P5b (landed): the `:edit` folder, its REPL and write tool, and
  per-role houses (decision 14).
- P5c `/setup`, first slice (decision 17): the settings list, the
  operator-only list, check and apply methods (I1, I5, I6), the rewrite-clj
  edit of relay.edn, live reload in serve for everything but the listener,
  and relay-tui's `/setup` and Settings line. One item end to end:
  Reminders and calendar for the main role (decision 18), with the EventKit prompt
  started from the screen, the diff shown, and Kira's press applying it.
  Done when Kira turns them on for the steward from the app without a
  restart or a terminal (E5).
- P5d Folders in `/setup`: read, tidy and edit folders for a role, with the
  split-by-task refusal shown on the screen (#377). It is threat-model
  work, so it gets the full loop and an adversarial review.
- P5e The rest of the list: mail, web search with its Brave key, MCP
  services (`relay connect` started from the screen, and local servers
  over stdio, relay#486), a command-line tool (relay#485, decision 19),
  GitHub, pushes, and the background service. The CLI item's slice is
  the `issues` CLI feeding a Projects page. The CLI and stdio items are
  threat-model work: full loop and an adversarial review.
- P5f The steward proposes a change and relay opens `/setup` with it
  filled in (decision 3). Only Kira's press applies it.

### P6 Compose anywhere
- More places, chosen by the agent: the home screen, inline in a conversation
  (relay#111), the sidebar. relay#113's questions get answered by the
  placement model, not a new one.
- Scope set by what Kira finds using P1 to P5.

### Direction: a page becomes a dashboard (Kira, 2026-11-19; not yet a phase)
- Kira's picture: pages grow past simple lists into whole dashboards for a
  task or an area. Her nonprofit assistant's page might show the grants in
  progress, the current financial situation, the upcoming concerts and some
  todos, side by side. The chat stays a short strip across the full width
  at the bottom (decision 13). The width above it is the agent's to lay out.
- What that asks of the pieces, so phases before it don't close it off:
  - relay owns the layout as data: a page is A2UI rows and columns of
    widgets, and relay-tui and the native apps each draw the same tree.
  - A widget shows live state from relay (a tracker, the calendar, memos,
    figures), so it stays current without the agent rebuilding the page.
    Where a number comes from shows, as with E3.
  - New widget kinds (a figure, a table, a small chart) join the shared
    A2UI catalog one at a time, each drawn by every client. Each one is
    checked against E6, so nothing a role builds looks like relay's own
    screens.
- It follows P6, and Kira's use of pages decides which widgets come first.

Triage after each phase places banked findings: the architect looks for a
shared cause, and product places the rest now, later, drop, or a question for
Kira.

## Baseline

Measured 2026-11-17 on `main` @ 1d5aa250, before any change:

| Suite | Result |
|---|---|
| `bb test` | 1279 tests, 10275 assertions, 0 failures, 2m 26s |
| live evals | last recorded run in test/scenarios/BASELINES.md; four regression cases missing since B12b (relay#90) |

Known flakes: the labels-test property on seed 1792892445485 (relay#80), the
ready-view property on seed 6561552371814650667 (relay#122), and agentloop's
TestGroupLeaderIsASentinel (relay#86).

## Log

One file per entry under `docs/plans/log/`, named `YYYY-MM-DD-<phase>.md`.
