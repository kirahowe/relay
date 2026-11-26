# relay's client protocol

`relay acp` speaks the [Agent Client Protocol](https://agentclientprotocol.com)
to its client, whether it is a bridge to `relay serve` or runs the hub in
its own process. A plain ACP client needs nothing on this page. This page
lists what relay adds: every `_relay/*` method and notification, and every
`_meta` key relay sends or reads. relay-tui is the client that uses them;
each entry says what in relay-tui depends on it.

The code is the truth, and this page follows it: `relay.hub`
(`dispatch-request`, `client-notification`), `relay.workspace`,
`relay.dispatch` (`extension-handler`), `relay.acp` and `relay.serve`. If
they disagree, fix this page.

## Scope

Each method is about the connection or about one conversation.

- A **connection** method names no conversation and works on a connection
  that has none open. It takes no `sessionId`, and the board's and the
  messages' methods refuse one like any parameter they do not take
  (-32602).
- A **session** method is about one live conversation. Its `sessionId`
  names a conversation this connection is attached to. Without one, relay
  takes the only conversation the connection is attached to or, before it
  has one, the conversation of the role `relay acp <role>` was given. A
  `sessionId` the connection is not attached to is refused (-32602).

## Errors

Errors are JSON-RPC errors. The codes that matter:

| code | meaning |
|---|---|
| -32601 | No such method. relay answers this for a `_relay/` method it does not have. A plain ACP agent answers it for every `_relay/` method, which is how a client tells relay from one. |
| -32602 | The params are wrong: an unknown parameter (named in the message), a missing one, or a conversation that is not live or not this connection's. |
| -32600 | The request cannot be taken: a request id already in use on this connection, `_relay/connect` anywhere but first on the socket, or a second `session/new` for a conversation still opening. |
| -32000 | relay refused it. The message is relay's reason, written for the operator, such as "The board holds at most 30 active cards. Archive one first." |

A client should show an error's message escaped, as relay-tui does: it is
relay's text, but it can quote a card number or path the client sent.

## Methods: the connection

### `_relay/connect`

Sent by `relay acp` itself, never by a client. When `relay acp` is a bridge
to `relay serve`, its first line on the service's socket is this
notification, `{"role": string or null}`, which tells the service which
role `relay acp <role>` was given. relay takes it only as the first line
on the socket. A request anywhere else
gets -32600, and a notification anywhere else is dropped. A connection
over stdio (the hub in `relay acp`'s own process) is set up from its
command line instead.

### `_relay/roles`

- Scope: connection.
- Params: none.
- Answer: `{"roles": [Role]}`, every active role in `relay roles` order.
  A Role is `{"id", "title", "labels": [string], "working": bool,
  "conversation": null or Conversation}`. A Conversation is
  `{"sessionId", "openedAt", "lastActivity", "turn", "turns", "unread":
  bool}`. Times are ISO-8601 instants. `turn` is `"idle"`, `"running"` or
  `"queued"` (a prompt waits for the role's scheduled work). `sessionId`
  can be null before the first turn. `title` is ready to show, as a
  card's text is: a role that may hold outside text can set a title, so
  when the title's labels are contaminated its links are broken, and
  hidden characters and newlines are shown as `\u{XXXX}`. A client shows
  it as it is, without escaping it again. The `title` of a `session/list`
  entry is the same text.
- After it: `_relay/roles/changed` whenever any of it changes.
- relay-tui: the sidebar and list of roles, the marks beside each role,
  which conversation to attach to, and when to close what a replay left
  open (the turn going idle). relay-tui asks once, right after
  `initialize`.

### `_relay/threads`

- Scope: connection.
- Params: none. Asking subscribes the connection: relay then sends
  `_relay/threads/changed` whenever the list changes.
- Answer: `{"threads": [Thread]}`, every thread of every active role,
  role by role in `relay roles` order, and within a role its
  conversations first and then its tasks, each latest first (at most 200
  of a role's, the newest; the rest stay in the log). A Thread is
  `{"id", "kind", "role", "name", "state", "startedAt", "lastActivity",
  "retired": bool}` and, by kind:
  - `"conversation"`: the operator talks with the role in it. `state` is
    `"live"` (relay holds it open) or `"ended"`. It adds `"sessionId"`
    (null before its first turn, and for an ended one), `"turn"`
    (`"idle"`, `"running"` or `"queued"`), `"turns"` and `"unread"`.
    `name` is the title relay made of its first exchange with one model
    call through the role's harness (null until it has one).
  - `"task"`: work the role did that the operator did not start by
    talking, from a memo (another role's, the operator's or an outside
    one) or from a routine. `state` is `"running"` or `"done"`. It adds
    `"askedBy": {"kind", "name"}`, `kind` being `"role"`, `"routine"`,
    `"operator"` or `"outside"` and `name` the role's title, the
    routine's name, null for the operator, or the sender. `name` is the
    memo's subject, or the routine's name. A task is read-only: relay
    refuses every prompt, load and end for it, and a task has no
    session.
  Names are ready to show, as a role's title is: hidden characters and
  newlines are shown as `\u{XXXX}`, and the links of one that an outsider
  may have shaped (a memo's subject, a title made of a conversation that
  read outside text) are broken. A client shows a name as it is.
- A thread **retires** when it has had no new turn for 14 days (a task
  counts from when it ended; one that runs, and a conversation in a turn,
  never retires). `"retired": true` is relay's, from its log and its
  clock, and it changes with time alone, so `_relay/threads/changed`
  follows when the day comes. Nothing is deleted: a retired thread stays
  in the list and can be read.
- relay-tui: the Roles box lists each role's threads under it, tasks
  marked as tasks with who asked, and the retired ones under "older".

### `_relay/threads/read`

- Scope: connection.
- Params: `{"thread"}`, a thread's id as `_relay/threads` gave it.
- Answer: `{"thread": Thread, "entries": [Entry]}`. An Entry is
  `{"kind", ...}`: `"given"` (`text`: what the role was given, a prompt
  or the operator's message), `"said"` (`text`: what it sent back),
  `"call"` (`tool` and `text`: the call's input as the model wrote it,
  so each search's query and each fetch's address), `"result"` (`tool`,
  `text`, `error`: what the call returned), `"refused"` (`tool`, `text`:
  a call relay's policy refused, and why) and `"gap"` (`skipped`:
  entries left out of the middle; the first 40 and last 359 are kept).
  A text is cut at a word at 4000 characters. When the thread may hold
  outside text (the labels its wake ended with say so, or it still runs,
  or relay was told none) every text is made inert as a conversation's is:
  links broken, hidden characters shown. Reading changes nothing.
- Errors: -32602 "There is no thread ..." for an id relay does not list.
- relay-tui: opens a task, or a conversation that ended, to be read, drawn
  as a conversation is with no input.

### `_relay/threads/reopen`

- Scope: connection.
- Params: `{"thread"}`.
- Answer: `{}`. relay records that the operator reopened the thread, so it
  counts from now and is not retired.
- Errors: -32602 for an id relay does not list.
- relay-tui: opening a retired thread asks for this, then reads it.

### `_relay/threads/dump`

- Scope: connection.
- Params: `{"thread"}`.
- Answer: `{"dir"}`, the folder relay wrote the thread's whole record to,
  raw, under `<data>/runs/_dumps/` (as `relay dump` does). relay picks the
  folder; a client cannot name one. Nothing in the folder is made inert.
- Errors: -32602 for an id relay does not list.
- relay-tui: `ctrl+x` on a thread it shows, for debugging; the footer
  says where the folder is.

### `_relay/cards`

- Scope: connection.
- Params: `{"archived": true}` to include archived cards, or `{}`.
  Anything else, `sessionId` included, is refused (-32602).
- Answer: `{"rev": int, "cards": [Card], "pages": [Page]}`. `rev` is the
  seq of the log's last event. Cards are in their wire form (below).
  `pages` is the arrangement of the app, in order (see Pages below).
- Errors: -32000 "relay has not read the board yet. Try again." just after
  start.
- After it: the first call subscribes the connection to
  `_relay/cards/changed`.
- relay-tui: the board, which belongs to the app, not to a conversation.
  It asks once the connection is up (after `initialize` against the hub,
  after `session/new` against a single agent) and again on `r` or after a
  failure. A -32601 answer means the agent has no board: the pane shows
  the conversation's items, which is what keeps plain ACP agents working.

### `_relay/cards/op`

- Scope: connection.
- Params: `{"card": int, "op": string}` and the op's fields: `item`,
  `row`, `column` (ints), `state` (`"open"`, `"done"` or `"skip"`),
  `text`, `components` (a list), `path` (a string), `value` (any JSON),
  `component` (a string) and `seen` (the rev the client last saw). The ops are
  `retitle`, `archive`, `restore`, `add`, `tick`, `untick`, `edit`,
  `remove` (checklists), `set`, `add_row`, `add_column`, `rename_row`,
  `rename_column`, `remove_row`, `remove_column` (trackers), `write`
  (notes) and `input`, `data`, `components`, `press` (surfaces, described
  under a surface card below); `relay.cards/ops` has the fields each needs.
  Any other parameter, `sessionId` included, is refused and named, so a
  typo such as `iten` or `sen` fails instead of passing as success.
- Answer: `{"card": Card, "changed": bool}`. `changed` is false when the
  op would change nothing, and then nothing is recorded.
  `notes` (strings) is present when relay cleaned hidden characters out of
  the text the op carried: one plain line per change, to show the operator.
- Errors: -32602 for the params; -32000 for relay's refusal, such as a
  card or item that does not exist, a limit, or a stale edit: an op that
  changes text is refused when that text was written after `seen`, an
  archive is refused when the card changed in any way after `seen`, and
  a `seen` past every rev in the log is refused too. A surface's `input`,
  `data` and `components` need `seen` and are refused unless it is the
  card's rev now.
- The op is the operator's, with no labels. Every other subscribed connection is sent
  the card in `_relay/cards/changed`; this one gets it in the answer.
- relay-tui: every key that changes a card. It sends `seen` with every
  edit, waits for the answer before taking another op, and on a refusal
  shows relay's reason and reopens the input with what was typed.

### Pages

A page is a place a card of any kind is put, listed in the client's sidebar
and drawn in its main area. The arrangement is in relay's log, so every
client draws the same app. A Page is `{"id": string, "kind": "board" or
"page", "title": {"text": string, "outsider": bool}, "cards": [int],
"owner": string, "presses": [Press]}`.

- A page's `owner` is the role that keeps it: the role that owns its card,
  when that role is still there to be told. On the board it is the main
  role (the one relay.edn names as the dead-letter handler, steward by
  default), when that role is active. It is absent on a page whose card the
  operator wrote, on a page whose role has been removed, and on the board
  when the main role is gone. It is where a client sends what the operator
  types under the page: the owner's conversation. A client works the owner
  out of nothing it draws, and a page with no `owner` has no one to talk to
  under it.
- A page's `presses` is relay's answer to what its buttons' presses have
  come to. It is absent when none is waiting, and otherwise lists the latest
  press of each button on one of the page's cards: `{"card": int,
  "component": string, "to": string, "since": ISO-8601 instant, "state":
  "sent" | "working" | "done"}`. `to` is the role it went to. `state` is
  `sent` while the memo waits for the role to take it up, `working` once a
  wake of the role has it, and `done` once the role has closed its memo. A
  `done` press stays listed until the button is pressed again, so a client can
  say the role finished rather than the press merely vanishing. A press whose
  memo died is not listed. A client draws the list as it is ("Sent to
  Steward", "Steward is working on it", "Steward is done") and works nothing
  out from the keys it sent.
  Pages change through `_relay/cards/changed` as before, whole, so every
  connection is sent a press as it goes through its states.
- The first Page is always `{"id": "board", "kind": "board"}`, which relay
  places itself. Its `cards` are the active cards that are on no page: the
  board a client already draws. The others follow in the order the operator
  sees them, each `"kind": "page"` with an id such as `"page-41"` that stays
  the same for the page's life, however pages are moved.
- A page's `cards` are the ids of the cards on it, all active: one, since
  a page is one slot and a card is on one page. A page whose card is
  archived is not listed, and does not count toward the most pages. The
  cards themselves come in
  `cards` as every card does: a client finds each by id.
- `title` is ready to show, as a card's text is: when `outsider` is true
  its links are broken, and hidden characters and newlines are shown as
  `\u{XXXX}`. A client shows it as it is.
- `kind` is the kind of place. A client that does not know a kind skips
  that page. Places other than pages come later as new kinds.
- A card on a page is also in `cards` of the answer and of every change,
  as before. A client draws it on its page and not on the board.
- relay-tui: PAGES in the sidebar lists the pages in order, `enter` on
  one opens it in the main area at full width with the card (a checklist,
  tracker, note or surface) drawn as on the board, and it keeps the page by its id.

### `_relay/pages/op`

- Scope: connection.
- Params: `{"op": "move" | "remove", "page": string, "to": int}`. `page`
  is a Page's id (the board cannot be moved or removed). `to` is the
  position among the pages after the board, from 0, and only `move` takes
  it. Any other parameter is refused (-32602).
- Answer: `{"pages": [Page], "changed": bool}`. `changed` is false when the
  op would change nothing. A removed page's card is not archived: it
  goes back to the board.
- Errors: -32602 for the params; -32000 for relay's refusal, such as a page
  that does not exist.
- The op is the operator's, with no labels. Every other subscribed connection
  is sent the arrangement in `_relay/cards/changed`.

### `_relay/messages`

- Scope: connection.
- Params: `{"limit": int}`, how many of the newest to send, from 1 to
  500 (100 when left out), or `{}`. Anything else, `sessionId` included,
  is refused (-32602).
- Answer: `{"rev": int, "messages": [Message]}`, newest first. `rev` is
  the seq of the log's last event. Messages are in their wire form
  (below).
- Errors: -32000 "relay has not read its messages yet. Try again." just
  after start.
- After it: the first call subscribes the connection to
  `_relay/messages/changed`.
- This is the client channel: every message relay tells the operator is
  here, whichever other channels relay.edn routes it to, and whatever
  became of those deliveries.
- relay-tui: not used yet. It reads `_relay/ready` instead, which
  carries the messages with everything else prepared for the operator.

### `_relay/ready`

- Scope: connection.
- Params: `{"limit": int}`, how many of the newest items to send, from 1
  to 500 (60 when left out), or `{}`. Anything else, `sessionId` included,
  is refused (-32602).
- Answer: `{"rev": int, "timezone": string, "items": [Item]}`, items
  newest first. `rev` is the seq of the log's last event. `timezone` is
  the zone relay shows times in, relay.edn's `:timezone` as an IANA name
  (its normalized region id, such as `"America/Halifax"`; UTC in any
  spelling is `"UTC"`, and a whole-hour offset is its `Etc/GMT` zone), so
  a client can show times as relay does. An offset with no `Etc` zone,
  such as `+05:30`, is sent as the offset; a client that cannot read it
  keeps its own zone. `_relay/ready/changed` does not
  repeat it. This is the client channel's view of
  everything prepared for the operator: what relay told her, drafts a
  role made with an edit tool that is not relay's own, entries on the
  agent's calendar that have not ended, findings a role put on the
  board, and file moves with their undo. An alert about a trouble that
  is over (the model runner works again, a source can be checked, a tool
  that was not set up works) is left out, and leaves a client's view as a
  `gone` id in `_relay/ready/changed`.
- An Item is `{"id", "kind", "at", "seq", "title", "lines": [string],
  "from": string or null, "outsider": bool}` and what its kind adds.
  `seq` is the log's number of the event that made the item; items with
  the same `at` are newest first by it, then by `id`. `id` is
  stable and names the kind and its number (`"message:7"`,
  `"prepared:12"`, `"event:3"`, `"card:9"`, `"move:4"`). `kind` is
  `"message"`, `"draft"`, `"event"`, `"finding"` or `"move"`; a client shows any other kind by
  its title and lines. `at` is when it was made, as an instant. `title`
  and every line are already safe to show: hidden characters are visible,
  and links are broken when an outsider may have written the text, with
  no mark of its own; refs read as words. `links` and `linksLeftOut` are
  the live links the item's text holds (see Live links). `from` is the one line saying
  what outside text the item drew on, such as `"Drew on: a mail from
  x@y.org; the web page office-holidays.html"`, and is null for the
  operator's own things and relay's own messages. It names only what the
  session that made the item read directly in its wake, never what was
  merely in its prompt, and never a label. `outsider` is true when it
  drew on outside text.
  - `message` adds `"message"` (its number), `"messageKind"` (`note`,
    `alert`, `digest` or `reply`), `"urgency"`, `"thread"`, `"replyTo"`
    (the number to answer it under, or null when relay wrote it itself and
    nobody can answer) and `"replies"`, `[{"at", "text"}]`, the operator's
    answers. A daily note also has `"acts"`, `[{"n", "op", "line",
    "done", "offer"}]`: for each numbered item, the note's own number
    `n`, what it offers (`"revert"` or `"dismiss"`), the index in `lines`
    of the line that begins with that number, `done` (null, `"reverted"`,
    `"dismissed"` or `"declined"`, whichever note or command did it), and
    `offer`, true when the item has an offer of help that can be turned
    down on its own. `_relay/messages/act` takes `n`. A message whose
    sections have headings also has `"sections"`, `[{"heading", "lines"}]`:
    the same lines as `lines`, in order, under their headings, so a client
    showing it whole keeps them. `heading` may be null.
  - `draft` has, in `lines`, where the tool said it put the draft and a
    start of its text.
  - `event` adds `"start"` and `"end"`, instants.
  - `finding` adds `"card"`, the card's number.
  - `move` is a files_move call. Its first line is a summary ("41 files
    in notes, into 13 folders") and each later line is one file, `from →
    to`, relative to the folder the role was granted, which the summary
    names by its short name (when a call spans several granted folders,
    each line starts with its folder's name). `title` is the file's name,
    or the count. No line holds a full path or names the role. `from` says
    where what the role read before it came from. It adds `"move"` (the call's number), `"role"`,
    `"undo"` (the number to give `_relay/undo`, or null when nothing is
    left to undo) and `"undone"` (true once all of it is put back).
  - A client that does not know a kind shows its title and lines.
- Errors: -32000 "relay has not read what is ready yet. Try again." just
  after start.
- After it: the first call subscribes the connection to
  `_relay/ready/changed`.
- relay-tui: the ready view (`R`). It asks once the connection is up, so
  the keys row can count what is there.

### `_relay/reply`

- Scope: connection.
- Params: `{"inReplyTo": int, "text": string}`: the number of a message
  (an item's `replyTo`) and the operator's answer, at most 4000
  characters. Anything else is refused (-32602).
- Answer: `{}`, once relay has recorded the reply, with `"notes"` (a
  list of plain lines) when relay cleaned the text first: the reply is
  cleaned like anything the operator pastes (`relay.text/sanitize-input`).
  The reply is the operator's own (a client channel is the operator's
  hand), so it takes the same path as a verified mail reply: a
  `message/replied` event on the message (`replies` on its item, and every
  subscribed connection is sent the item changed), and a memo from the
  operator to the role that wrote the message, quoting it and saying which
  message it answers. When the message was a memo to the operator, that
  memo is closed as answered. The role answers with `tell_operator` and
  `in_reply_to`. A daily note is relay's own but can be answered too:
  the memo goes to the role that writes it (`:daily-note :role`), and
  "revert 1", "not 2" or "drop 2" in the reply is done as
  `_relay/messages/act` would, with relay's answer in the thread, delivered to the client
  alone. A reply that says nothing else makes no memo.
- Errors: -32000 with relay's reason: no such message, a message relay
  wrote itself other than the daily note ("there is nobody to answer
  it"), or a role that is gone.
- relay-tui: `a` on a message in the ready view (selected or open
  whole; Enter opens it, it does not reply), then Enter to send. One reply at a time is in flight, and a refusal gives the
  words back.

### `_relay/settings` and `_relay/settings/answer`

- Scope: connection. The operator's own: a client connection is her hand,
  as for `_relay/reply`. No tool, card op, page op or press, and no
  surface function, can reach them, and a `_relay/` line from a
  conversation's agent is dropped before relay dispatches it.
- `_relay/settings` params: `{}`; anything else, `sessionId` included, is
  refused (-32602). It starts or restarts this connection's settings flow
  and answers a Screen: the list of what can be turned on.
- `_relay/settings/answer` params: `{"step": string, "value": string |
  [string]}`, and nothing else (-32602). It answers the screen last sent
  and gets the next Screen. A `step` that is not the one being asked
  returns the current screen with `"problem": "That question is no longer
  being asked."` (not an error), so a late answer cannot answer the next
  question. Before `_relay/settings` was sent, or while an earlier step is
  still running (macOS can take a while to answer an access question),
  it is refused (-32000).
- State is the connection's and goes with it. A flow is not shared and
  keeps nothing a second connection can see.
- A Screen has first run's shape (`relay.firstrun/screen`): `"step"`,
  `"title"`, `"lines"` (a list of text), `"ask"`, `"done"` and, when the
  last answer was refused, `"problem"`; `"n"` and `"of"` are left out.
  `"ask"` has a `"kind"`:
  - `"choice"`: `"options"` (`[{"value", "label"}]`) and the `"default"`
    value. The answer is one option's `value`.
  - `"multi"`: `"options"` as for a choice, and `"defaults"`, the values
    ticked at first. The answer's `value` is an array of the ticked
    values, possibly empty. The values are positions ("0", "1", ...), not
    the titles, so a title never has to survive a round trip.
  - `"continue"`: a notice relay waits on. Enter sends `"ok"`.
  - `"text"` and `"secret"` are first run's, and `/setup` does not ask
    them yet.
  - `"none"`: the screen ends. `"done": true` with `"none"` means the
    client closes the overlay.
- Every string in a Screen is ready to show: a calendar's or reminder
  list's title comes from EventKit, where the owner of a shared calendar
  wrote it, and a role's title is role-written, so each has had its links
  broken and its hidden characters made visible
  (`relay.text/safe-line`). The change to relay.edn is shown as "- " and
  "+ " lines, safe in the same way.
- The flow so far (`relay.settings`): `list` (every item with its state,
  and Close), then for Calendar and reminders on this Mac `apple` (turn
  on, change, turn off, back; it names the main role, which always gets
  them, and the person is never asked about roles), `apple-access` (only
  when macOS has not allowed Calendar or Reminders: try again, back),
  `apple-calendars` and `apple-lists` (a `"multi"` each), `review` (the
  exact change, and Apply) and `apple-done`.
  A step the flow cannot continue from, such as a relay.edn it cannot
  read, is `error` with a `"continue"`. Which steps exist is relay's to
  change: a client draws what a Screen says and decides nothing.
- Apply writes relay.edn only when it is still the file the review was
  made from; if it changed, the answer is the review rebuilt from the new
  file with `"problem": "relay.edn changed since you reviewed this.
  Review it again."`. The running service reads the new file at once, with
  no restart (`relay.live-config`).
- relay-tui: `/setup` in the composer and the Settings line in the
  sidebar.

### `_relay/undo`

- Scope: connection.
- Params: `{"move": int}`: a move item's `undo`. Anything else is refused
  (-32602).
- Answer: `{"lines": [string], "summary": string}` once relay has put the
  move back: the same lines `relay undo` prints, and a short plain
  `summary` for a status line ("Put back 3 of 4 files."). It runs the same code as `relay undo`:
  each moved thing that is as the move left it goes back exactly, and
  the folders the moves made are removed once empty. A moved file that
  was changed or moved again, or whose old place holds something new,
  stays, and `lines` names it, relative to the granted folder, with why.
  The item then comes changed, with `undone` once all of it is back.
- Errors: -32000 with the reason when nothing could go back, touching
  nothing: each file that could not, and why, relative to the granted
  folder, with no headline (the client says it was not undone); or the move was already undone, there is no such move, or
  relay stopped during the move (the reason then lists the moves to
  check by hand).
- relay-tui: `u` on a move item in the ready view; the status line shows
  `summary`.

### `_relay/messages/act`

- Scope: connection.
- Params: `{"message": int, "item": int, "op": string}`: a daily note's
  id, the number of one of its items, and, optionally, `op`: `"revert"`,
  `"decline"` or `"dismiss"`. Anything else is refused (-32602).
- Answer: `{}` once relay has done it: an item whose `action.op` is
  `"revert"` has its change undone (what was there before is put back);
  one whose op is `"dismiss"` is dropped for good, from this note and
  every later one, or, with op `"decline"`, keeps its place and loses its
  offer, in this note and every later one. Without `op` relay does what
  the item offers. Declining an item with no offer is refused and changes
  nothing.
- Errors: -32602 for the params; -32000 for relay's refusal, such as an
  item the note does not have, one done already, or adding or removing a
  role, which is never undone.
- The act is the operator's, with no labels. The message's `rev` moves
  and `_relay/messages/changed` sends it again, with the item's
  `action.done` set.
- relay-tui: `v` (revert), `n` (no to the offer) and `d` (drop) on a
  numbered item of a daily note opened whole in the ready view. The item numbers are the note's
  own, and the ready item lists them as `acts` (see `_relay/ready`).

### `_relay/links`

- Scope: connection.
- Params: none. Anything, `sessionId` included, is refused (-32602).
- Answer: `{"rev": int, "live": [string], "links": [{"address",
  "shown"}]}`: every live link, in order, each one http or https
  address in plain ASCII (`relay.text/link?`). `links` holds the same
  addresses, each with the broken form text shows it in, so a client can
  anchor a link in conversation text sent before the link was kept with
  no breaker of its own. `rev` is the seq of the log's last event.
- Errors: -32000 "relay has not read its links yet. Try again." just
  after start.
- After it: the first call subscribes the connection to
  `_relay/links/changed`.
- This is the set relay lists from, under `links`, on a card, a message
  and a ready item (see Live links). It is here for a client's own
  check. A client that draws outside text should let a terminal or a
  browser follow an address only when it is in this set, character for
  character, and break every other, whatever the text around it looks
  like. Text can reach a client by a path relay did not make safe (a
  conversation's own text does, see below).
- relay-tui: asked once the connection is up. A link in outside text is
  drawn as a hyperlink only when it is a member. Its text is the broken
  form either way, and the address goes to the terminal only as the
  hyperlink's target. With no answer (-32601 from an older relay) no
  link is a hyperlink.

### `_relay/links/keep` and `_relay/links/drop`

- Scope: connection.
- Params: `{"address": string}`: the link as the client showed it, whole
  or in the broken form relay sends (`hxxps://x[.]example/a`), so a
  client sends back what is on its screen and works out no address for
  itself. Anything else is refused (-32602).
- Answer: `{"changed": bool}` once relay has recorded it. `changed` is
  false when the link was already live (keep) or already dropped (drop),
  and then nothing is recorded. `notes` (strings) is present when relay
  cleaned hidden characters out of the address first.
- Errors: -32602 for the params; -32000 with relay's reason when the
  address is not one a live link can be. The message begins "A link is
  one http or https address in plain ASCII" and says what else it must
  not hold.
- The act is the operator's, with no labels, the same command `relay
  link` and `relay link drop` submit. No role has it. A kept link is
  listed from then on wherever relay shows text that holds it, and a
  dropped one stays out even when a scout is shown it again.
- After it: every subscribed connection, this one included, is sent
  `_relay/links/changed`, and then the cards, messages and ready items
  that read differently for it.
- relay-tui: `L` on a card or on something in the ready view lists the
  links in it, the live ones relay listed and the broken ones in its
  text. Enter on a broken link asks first and then sends
  `_relay/links/keep` with the link as the list shows it. `d` on a live
  one asks first and then sends `_relay/links/drop` with the address
  relay listed. When relay refuses, the list shows its reason.

## Methods: a session

### `_relay/seen`

- Scope: session.
- Params: `{"sessionId", "turn": int}`.
- Answer: `{}`, once the log records that the operator has read the
  conversation through `turn`.
- Errors: -32602 "There is no live conversation ..."; -32000 when the log
  refuses it.
- relay-tui: sent when the conversation is on screen, attached, scrolled
  to its end and idle, so the unread mark clears on every device.

### `_relay/conversations/end`

- Scope: session.
- Params: `{"sessionId"}`.
- Answer: `{}` once the conversation has ended. A running turn is
  cancelled first.
- Errors: -32602 when there is no live conversation by that id.
- relay-tui: X while moving, then y to confirm.

### `_relay/items`

- Scope: session. Answered by the conversation's proxy (`relay.dispatch`),
  never by the agent.
- Params: `{"sessionId"}`.
- Answer: `{"items": [Item]}`, newest first. A shown doc is `{"kind":
  "shown", "ref", "path", "callId", "at", "title", "text", "sources":
  [{"title", "ref"}], "labels", "version"}`. `text` is the doc's content
  as it is, and `labels` say where it came from.
- relay-tui: the conversation's workspace items. Asked when the
  conversation attaches and whenever a display arrives. A
  -32601 answer makes the pane fall back to the items relay-tui saw
  itself.

### `_relay/resolve`

- Scope: session, answered by the proxy.
- Params: `{"sessionId", "ref"}`, a reference as the model wrote it, such
  as `[[fact:12]]`.
- Answer: `{"ref", "kind", "status"}`, with `"title"`, `"text"`,
  `"labels"` and `"target"` when relay has them. `status` is `"ok"`,
  `"missing"` or `"external"`.
- Errors: -32602 "_relay/resolve needs a ref."
- relay-tui: the references cited in the latest reply, each asked once.

## Notifications from relay

| method | scope | params | relay-tui |
|---|---|---|---|
| `_relay/roles/changed` | connection | `{"roles": [Role]}`, the whole roster, sent when any of it changed since this connection was last sent it | replaces the roster whole |
| `_relay/threads/changed` | connection | `{"threads": [Thread]}`, the whole list, sent when any of it changed since this connection was last sent it, to a connection that has called `_relay/threads` | replaces the list whole; a thread being read is read again when it moved on |
| `_relay/cards/changed` | connection | `{"rev", "cards": [Card], "pages": [Page]}`; `pages` is present only when the arrangement changed, and is all of it. `cards` is every card whose rev is not the one this connection was last sent, archived cards included so the client can drop them, and every card whose `links` changed because a link became live or was dropped since, at the same rev | updates the one board, open conversation or not; a changed card brings the board into view unless the operator is busy in the pane |
| `_relay/messages/changed` | connection | `{"rev", "messages": [Message]}`, oldest first: every message made, or whose deliveries changed, since this connection was last sent messages, and every one whose `links` changed because a link became live or was dropped since | not used yet |
| `_relay/ready/changed` | connection | `{"rev", "items": [Item], "gone": [id]}`: every item new or different from what this connection was last sent, and the ids of those that left (an event that ended, a card archived, an item that fell past the newest 60) | applies them to the view it holds, which is the same as asking again |
| `_relay/links/changed` | connection | `{"rev", "live": [string], "links": [{"address", "shown"}], "gone": [string]}`: the links that became live, under `live` and with their shown forms under `links`, since this connection was last sent the set, and the ones that no longer are. It is sent before anything else made from the same state: any `_relay/cards/changed`, `_relay/messages/changed` or `_relay/ready/changed`, and the answer to a `_relay/cards/op` or a keep or drop | adds and removes them in the set it holds |
| `_relay/replayed` | session | `{"sessionId", "truncated": bool}`, after the replay that follows `session/load` or an attaching `session/new`; `truncated` says the oldest updates were dropped | marks the conversation loaded, says so at the top when truncated, and stops calls the replay left open once the roster says the turn is idle |

A conversation's own text (`session/update`) is made inert by relay
before any client sees it, once the session may hold outside text: the
labels its session started with, or any agentloop sent since, say so, or
relay was told none (relay#104). `initialize`'s `_meta` says
`"relay/inertText": 1` when relay does this.

- Every link is broken as in a card's outside text (Live links), in
  every string of every update, map keys included, whatever the field
  or the kind of update. Only these pass as they came:
  `sessionUpdate`, `toolCallId`, `messageId`, `kind`, `status`,
  `currentModeId` and `locations` (a call's paths), and in its
  content a block's `type`, a terminal's `terminalId` and a diff's
  `path`. In `_meta`, `agentloop/labels` passes too.
- Hidden characters are shown as `\u{XXXX}` and every backslash as two,
  as on a card, except the joiner or selector that holds an emoji
  together, which is sent as it is.
- A content block that is not text (an image, audio, a resource or a
  link to one) arrives as a text block that names it, broken: a client
  that renders Markdown would otherwise fetch an image's address with
  no click.
- relay sends whole words only. It holds back the end of a chunk until a
  space, the end of the turn or the end of the conversation. When
  another update of the conversation must go first, or a word runs past
  4,096 characters, the held piece goes out with every dot and colon
  broken. An update that carries no text drawn among the words goes
  past the held piece and leaves it whole: a `usage_update`, a
  `current_mode_update`, and a `session_info_update` with no title.
  agentloop sends a `usage_update` after each assistant message, so a
  message's last word often arrives after it.
- A message is consecutive `agent_message_chunk` updates until an
  update of another kind, and it runs on across the updates that carry
  no text. A message chunk whose text shows a live link
  carries `_meta` `"relay/links": [{"address", "shown"}]` and
  `"relay/linksLeftOut": n`, the same entries and limits as a card's,
  and the keys are absent when it shows none. Each `shown` occurs in
  that chunk's text, and is anchored by the rule in Live links. A
  client keeps the union for the message it is building, and may also
  anchor a `shown` from `_relay/links` that the text holds.
  `relay/linksLeftOut` counts the links left out of one chunk's text,
  so a client reads any nonzero value in a message as "some links were
  left out" rather than adding them up. Thought chunks, calls and plans
  never carry `relay/links`.
- A message chunk whose text cites references (`[[kind:id]]`, as
  relay.refs reads them: a known kind and an id on one line) carries
  `_meta` `"relay/refs": [string]`, each reference as written, once in
  the chunk, in order, and the key is absent when it cites none. A client
  keeps the union for the message it is building and never reads the
  words of a reply for references: which references a reply cites is
  relay's to say. A reference that a chunk boundary splits is listed on
  the chunk that completes it, and only on that one. Thought chunks, calls and plans never carry
  `relay/refs`.
- The replay holds the same text the live stream did, and lists links
  by the set as it is when the replay is sent.
- Text from a session whose labels are clean, and relay's own mirror of
  the operator's prompt, are sent as written.

relay also escapes, as CommonMark escapes them, the three pieces of
Markdown that make a link, an image or HTML: `](`, `]:` and `<` read
`]\(`, `]\:` and `\<`. A client that renders a reply as Markdown
then shows them as written and fetches nothing, and may render it so:
a backslash before a letter is literal there, so `\u{202e}` reads as written, and a doubled
backslash in prose reads as one, as the agent wrote it. Inside code,
backslashes show doubled.

A client draws such text as relay sent it: it is already inert, and a
client breaker of its own adds nothing. Its last check is the one it
makes for a card, that a hyperlink target is in `_relay/links`.

A client that draws conversation text itself, and not through a
terminal, turns its own link detection off for it and makes links only
from relay's data. One that shows a plain ACP agent, or a relay without
`relay/inertText`, still breaks links itself, taking hidden characters
out first. relay-tui: for such a session, `core.DropHidden` and its own
breaker.

A prompt's text is cleaned before the agent sees it: the text of text
blocks, embedded resources (`text` and `uri`) and resource links. Image and
blob data are not touched. When something changed, relay sends the
attached connections one `session/update` with `agent_message_chunk`
and `_meta` `{"relay/notice": true}`, whose text is one plain line per
change, when the turn starts. It is kept in the replay.

relay sends `_relay/cards/changed` only to a connection that has called
`_relay/cards`, `_relay/messages/changed` only to one that has called
`_relay/messages`, `_relay/ready/changed` only to one that has called
`_relay/ready`, `_relay/links/changed` only to one that has called
`_relay/links`, and `_relay/roles/changed` only to one that has called
`_relay/roles`. A replay starts with the session's latest labels (a
`session_info_update` carrying `agentloop/labels`) and usage, and keeps
consecutive text chunks of one kind merged.

relay drops any line from the agent whose method starts with `_relay/`,
and any response from the agent to a request it was not passed. Only relay
speaks these methods to the client.

relay never asks a client for permission. agentloop sends no
`session/request_permission`; if an agent sends one anyway, relay answers
it as cancelled (or, in the hub, with -32601) and no client sees it.

## `_meta` keys

| key | where | set by | meaning | relay-tui |
|---|---|---|---|---|
| `relay/hub` | `initialize` answer | relay | `1`: this is relay's hub, with the methods above | switches to hub mode; without it, single-agent mode |
| `relay/keeps` | `initialize` answer | relay | whether a conversation outlives this client: true when `relay serve` holds it | says "relay service not running: conversations end when you close this" while false |
| `relay/role` | `session/new` request | client | the role to open or attach to; without it, the `<role>` `relay acp` was given | names the role of each conversation it opens |
| `relay/new` | `session/new` request | client | `true`: open a conversation of its own with the role, besides any it has (a role keeps up to eight open); without it, the role's latest is attached to, or the first opened | `n` on the roles asks for one |
| `relay/role` | each `session/list` entry | relay | the role whose conversation it is | not read |
| `relay/attached` | `session/new` answer | relay | `true`: the role's live conversation was attached to, and its replay follows | not read |
| `relay/display` | a text block in a tool call's content | agentloop, from relay's tools | the display, `{"title", "body", "labels", "sources", "ref"}`; relay makes the block's own text inert and passes the display on unchanged | the workspace items; the block's text is not shown as the call's output |
| `agentloop/labels` | tool calls and `session_info_update`s | agentloop; relay sends the latest first in a replay | the session's labels | the status line, and defanging once contaminated |

Relay's README describes what relay does with each of these, and what it
does with a line that breaks the strict JSON rule.

## Live links

Text relay sends is inert. In text an outsider may have shaped, every
link is broken (`hxxps://x[.]example/a`), whatever is live, and a client
never turns text back into a link by reading it. The links relay can
account for (the web showed one to a scout, or the operator kept it with
`relay link`) travel beside the text, as data.

A card, a message and a ready item each carry `"links"`: a list of
`{"address": string, "shown": string}`, one for each live link its
outside text holds, in the order they first appear, each address once,
at most 50. They also carry `"linksLeftOut"`, how many more live links
the text holds than are listed, so that a link missing from the list
reads as a limit and not as relay's judgement. Both keys are always
there: an empty list, and 0.

```json
{"links": [{"address": "https://fund.example.org/apply?round=2027",
            "shown": "hxxps://fund[.]example[.]org/apply?round=2027"}],
 "linksLeftOut": 0}
```

- `address` is the link: one http or https address in plain ASCII, of
  relay's link shape. After the host it holds only letters, digits and
  `- . _ ~ / ? # & = % : + @`, it has no `://` after the first, and it
  ends in a letter or a digit, or a slash right after one. It holds no
  control character and no space, so it can go into an OSC 8 sequence as
  it is.
- `shown` is that address as the text shows it, in its broken form,
  character for character, after relay made the text safe. It occurs in
  the thing's own text where the link was written: the title, items,
  rows, columns or note of a card and its `text`; the subject, headings
  or items of a message; the title or lines of a ready item.
- A client may make an occurrence of `shown` the anchor of a hyperlink
  whose target is `address`. An occurrence counts when what follows it
  in its word, up to the next space or the end of the string, is at most
  six characters, each one of `) > " . , ; ! ] ' : ? * _ ~`. That is the
  rule relay used to find the link in what the role wrote
  (`relay.text/anchored` is the same rule for a terminal). So
  `hxxps://kept[.]example/fund` is anchored in
  `(hxxps://kept[.]example/fund).` and not inside
  `hxxps://kept[.]example/fund/x`. A client matches within one string,
  never across two, and before its own escaping changes anything. Where
  a full stop is followed by another mark, relay's text shows `[.]`, and
  the client leaves that occurrence alone.
- A client that cannot attach a target to text lists the links instead.
- The only thing a client follows, or lets a terminal follow, is an
  `address` from this list. It never builds an address from text,
  `shown` included.

When a link is kept or dropped, the `links` of every card, message and
ready item that holds it change, and relay sends that thing again
(`_relay/cards/changed`, `_relay/messages/changed`,
`_relay/ready/changed`).

Unchanged: a message item's `"link"`, the link relay built itself, and
text the operator or a clean session wrote, which is sent as written.

## A card's wire form

Cards use string keys and are ready to show. relay has already made every
text field safe: hidden characters shown as `\u{XXXX}`, and text whose
labels are contaminated defanged, with `"outsider": true` beside it. A
client renders what it gets and works nothing out for itself. `text` is
the card's text form, for a client that does not know its kind. `links`
and `linksLeftOut` are the live links the card's text holds (see Live
links).

```json
{"id": 1840, "kind": "tracker", "status": "active", "complete": false,
 "rev": 1842, "roleRev": 1840, "owner": "steward", "addedAt": "2026-10-20T15:03:00Z",
 "title": {"text": "Catch up monthly financials", "outsider": false, "rev": 1840},
 "progress": {"done": 6, "total": 24},
 "labels": ["private"],
 "rows": [{"id": 1, "text": "BMO", "outsider": false, "rev": 1840}],
 "columns": [{"id": 1, "text": "Jun", "outsider": false, "rev": 1840}],
 "cells": [{"row": 1, "column": 1, "state": "done"}],
 "links": [], "linksLeftOut": 0,
 "text": "Card 1840: ..."}
```

A card has two numbers. `rev` is the seq of the last event that changed
it, whoever wrote it, and is what `seen` is checked against. `roleRev` is
the seq of the last change that was not the operator's own: the event that
added the card, or a role's op of any kind, on its components, its data or
anything else. The operator's field save, tick, edit or archive, and the
clearing of a form that a press makes, move `rev` and leave `roleRev` where
it was, so `roleRev <= rev`. A client that makes a button wait before a key
can press it (relay#98) times the wait from `roleRev`, and keeps what the
operator last saw of a card against it: her own saves never start the wait,
and a role's change always does. It never works the difference out for
itself. Ops still carry `rev` as `seen`.

A checklist has `"items": [{"id", "text", "done", "outsider", "rev"}]`
and a note `"note": {"text", "outsider", "rev"}`. Only cells that are not
open are listed, and a note has no `progress`. An element's `rev` is
when its text was last written, which is what `seen` is checked against.

### A surface card

A card of kind `surface` is a screen a role built from relay's catalog,
`urn:relay:catalog:v1` (`resources/a2ui/relay_catalog.json`). It has the
fields every card has, no `progress`, and `surface`, which carries
[A2UI](https://a2ui.org) v1.0 messages:

```json
{"id": 1840, "kind": "surface", "status": "active", "complete": false,
 "rev": 1852, "roleRev": 1840, "owner": "steward", "addedAt": "2026-11-14T15:03:00Z",
 "title": {"text": "Pack for the lake weekend", "outsider": false, "rev": 1840},
 "labels": ["private"],
 "links": [], "linksLeftOut": 0,
 "surface": {
   "outsider": false,
   "a2ui": [{"version": "1.0", "createSurface": {
     "surfaceId": "card_1840",
     "catalogId": "urn:relay:catalog:v1",
     "components": [
       {"id": "root", "component": "Column", "children": ["count", "items"]},
       {"id": "count", "component": "Text", "variant": "caption", "text": "1 of 2 done"},
       {"id": "items", "component": "List", "children": ["item__0", "item__1"]},
       {"id": "item__0", "component": "CheckBox", "label": "Tent and stakes",
        "value": {"@path": "/items/0/done"}},
       {"id": "item__1", "component": "CheckBox", "label": "Sleeping bags",
        "value": {"@path": "/items/1/done"}}],
     "dataModel": {"items": [{"done": true}, {"done": false}]}}}]},
 "text": "Card 1840: ..."}
```

- `a2ui` is a list of agent-to-renderer messages that build the surface
  from nothing: one `createSurface` with its components and data model
  inline. A client drops what it held for the card and folds the list.
  The `surfaceId` is `card_` and the card's id.
- relay has already resolved the surface. No component holds a function
  call or a template: every `text` and `label` is the final string, and
  `children` is always a list of ids. A component drawn once per item of
  a list has the role's id, `__` and the item's position (`item__1`, or
  `cell__1__0` for a list inside a list).
- Every string is made safe like any card text, with the labels of the
  whole surface: if an outsider may have written any of it,
  `surface.outsider` is true and every link in all of it is broken.
- `links` and `linksLeftOut` are the live links the title and the
  surface's strings hold, as for any card (see Live links). relay reads
  them in the resolved strings, each one by itself, so a live link that
  `formatString` joins from pieces is listed, and two strings side by
  side never make one. Each `shown` is the form one of those strings
  shows the address in.
- Only an input keeps a binding. A CheckBox's `value` is either a
  literal, which the operator cannot change, or
  `{"@path": "/an/absolute/path"}`. `dataModel` holds the values at
  those paths and nothing else. A slot of a list that no input reads is
  null. A bound CheckBox always has `true` or `false` at its path: relay
  takes a binding only where the role's data holds one of the two. The
  same holds for a TextField (text at its path, one line of at most
  200 characters) and a ChoicePicker (a list of option values at its
  path, at most one). The text in `dataModel` at a TextField's path is
  made safe like any string of the surface: it may be the words the role
  started the field with, and what the operator typed is shown the same
  way.
- The components are Text (`text`, `variant` of `"body"` or
  `"caption"`), Row, Column and List (`children`; a List may have
  `direction` of `"vertical"` or `"horizontal"`), Card (`child`), Divider
  (`axis` of `"horizontal"` or `"vertical"`), CheckBox (`label`,
  `value`), TextField (`label`, `value`, and `variant` of `"shortText"`),
  ChoicePicker (`label`, `options`, `value`, and `variant` of
  `"mutuallyExclusive"`) and Button (`child`, `action`, and `variant` of
  `"primary"`). A ChoicePicker's `options` are `[{"label": "Drafting",
  "value": "drafting"}, ...]`, one to 20, each label made safe and each
  value letters, digits, spaces and `_ . , -`, so no value is text to
  draw. These two are A2UI v1.0's own TextField and ChoicePicker, with the
  properties a terminal can use.
- A Button's `child` is always a Text of one line, the label the
  operator presses. Its `action` is one of two, resolved:
  `{"event": {"name": "plan_route"}}`, which tells the role that owns
  the card (with a `context` of `{"name": {"@path": "/form/name"}}` for a
  form: see below), or `{"functionCall": {"@call": "relay:setInput", "args":
  {"path": "/items/1/done", "value": true}}}`, which sets the box bound
  to that path. A client does not run either itself: it sends `press`
  (below) and draws what relay answers. A client may show which of the
  two a button does, from `action`.
- A Text's `text` and a CheckBox's `label` are plain text, not Markdown.
  When `surface.outsider` is false, a client may dress a Text as it
  dresses a note card: `**bold**`, a `#` heading line and `-` list
  lines. When it is true, a client draws every string exactly as sent.
  Dressing takes characters away, and what is left could be an address
  relay never saw: `ev**il.**example` is no address until its
  asterisks go. A label is one line: relay turns its line breaks into
  spaces.
- relay's limits are under relay-tui's, so a surface relay accepts is
  one a client draws whole: at most 1,000 components once lists are
  drawn (200 as the role writes them), 12 deep and 200 children in one
  container. A string is at most 8,000 characters and all of a
  surface's strings together 16,000, counted before relay makes them
  safe: a hidden character is sent as `\u{XXXX}`, so a string can
  arrive several times that long. What bounds the size as sent is a
  limit in bytes: `surface.a2ui` and the lines of `text` below its
  first are together at most 128,000 bytes of UTF-8 as JSON, measured
  with every link broken, as it is sent. The card's other fields come
  to a few thousand bytes at most. A board of 30 surfaces is so under
  5 MB, inside the 10 MiB relay-tui
  reads in one line. relay refuses a change that would pass any of
  these, and checks them with every box unticked, the surface at its
  longest, so no `input` is ever refused by one.

What a client must do so that this stays safe:

- Draw only what `a2ui` holds, and show `text` for a kind or a component
  it does not know.
- Never draw two strings of a surface on one line with nothing between
  them. relay checked each string by itself, and two of them side by
  side could spell an address it never saw.
- Pass a surface's strings through whatever decides which links it draws
  as followable, as it does for any card text.
- Draw a surface only inside the client's own frame for its card. The
  frame is the client's: it names the card's owner and shows whether
  the surface drew on outside text (`surface.outsider`), and nothing a
  surface holds is drawn over it or outside it. A surface is a role's
  layout, so it must never be able to pass for one of the client's own
  screens, for relay's review and consent screens, or for a question
  the client itself asks.

The operator changes a surface with one op:

```json
{"card": 1840, "op": "input", "path": "/items/1/done", "value": true, "seen": 1852}
```

- `path` is where the input's value is in `dataModel`: the path a
  CheckBox's `value` is bound to, exactly as relay sent it. A path is
  `/` and then keys or positions with `/` between them. A key is 1 to 64
  of `A-Z`, `a-z`, `0-9`, `_` and `-`, never a `-` by itself, so
  neither side ever escapes anything in one.
- `value` is the new value, never "the other one", so sending an op
  twice does no harm: `true` or `false` for a CheckBox, a string of one
  line and at most 200 characters for a TextField (empty clears it), and
  a list of the values of the ChoicePicker's options, at most one, for a
  ChoicePicker (`[]` clears it). A client names the input by its `path` and
  the card's `rev`, the two things relay sent, and never by where the
  input was on the screen.
- relay applies every input. The client sends the op and draws the card
  that comes back, in the answer or in `_relay/cards/changed`. It does
  not show its own write first.
- `seen` is the card's `rev` as the client drew it, and it is required. A
  path into a list is a position, so an op made against an older rev
  could land on another item. relay refuses it instead.
- The answer is that of any op, and so is what the other connections are
  sent. An `input` adds no labels and wakes no role. What the operator
  types is theirs: relay cleans it like anything they paste
  (`relay.text/sanitize-input`) and says what it changed in `notes`, and no
  role can write a field through `input` (a role uses `data`, which adds
  the labels of what it read).

relay's refusals (-32000), which a client shows as they are:

| message | when |
|---|---|
| `input needs seen: the card's rev when you read it.` | no `seen`; the same for `data` and `components` |
| `Card 1840 has changed since rev 1852. Read the card again before you change it.` | `seen` is older than the card's rev. The message does not say which rev the card is at, so the op cannot be sent again without the card being read |
| `seen must be a rev you read. Read the card again for it.` | `seen` is past the card's rev |
| `Nothing on card 1840 takes input at that path.` | no CheckBox, TextField or ChoicePicker is bound to `path` |
| `A checkbox takes true or false.` | the value is not a boolean |
| `A text field takes one line of text, at most 200 characters.` | the value is not that |
| `A choice takes a list of the values of its options, one at most.` | the value is not that |
| `input is not an op on a checklist. ...` | the card is of another kind |
| `Card 1840 is archived. Restore it first.` | the card is archived |

The operator presses a button with another op:

```json
{"card": 1840, "op": "press", "component": "remove__1", "seen": 1852}
```

- `component` is the Button's `id` as relay sent it. In a list it names
  the item (`remove__1`), and relay tells the role which item it was.
- `seen` is required, as for `input`. relay finds the button in the
  surface as it was drawn at that rev, so the press is of what the
  operator saw.
- A button whose action is `relay:setInput` is that box's `input` op:
  it carries no text, adds no labels and wakes no role, and the answer
  and the other connections' notifications are those of an input. If
  the box already holds the value, the answer has `changed` false.
- A button whose action is an `event` changes nothing on the card. relay
  sends the card's owner a memo from the operator, in words of its own,
  that names the button, the card and the event and quotes the label as
  the role's writing. It carries the card's labels and its sources. The
  press is one step: in the same step relay clears the card's form fields
  (below), records the press as waiting on the page's `presses`, and wakes
  the role at once, whether relay runs as a service or as `relay acp` alone,
  rather than at the next tick. The answer is the card as it is now, with
  `changed` true.
- An event with a `context` is a form's button. Each field of the
  context is the absolute path of an input of the same card. A client
  sends nothing more with the press: relay reads what each field holds
  on the card, and the memo lists them by name, quoted, with a ChoicePicker
  as the labels of the options picked. The memo's labels and sources are
  the card's, and what the operator typed adds none (invariant I4): a
  field may hold the words the card's writer put there if the operator did
  not change it, and the memo says so. The operator never retypes the
  entry in the conversation.
- In that same step relay clears each field the context names to its empty
  value: a TextField to `""`, a ChoicePicker to `[]` and a CheckBox to
  `false`, as the operator's own input, with no labels. Only those fields of
  that card change. The role is told the memo is the only place the values
  are kept, and it never clears the form: text the operator types into the
  next entry while the role works is never erased. A client draws the
  cleared form from the card it is sent, and keeps no values of its own for a
  card after a press.
- Only the operator presses. No press changes relay's settings, and none
  answers a review or consent screen, which are other methods.
- A press wakes a role and costs a model turn, so a client takes one
  only from a key the operator pressed live, after the card has been on
  screen a moment, never from keys replayed after a reconnect. relay
  refuses a second press of the same button while the role has not
  closed the memo of the first, which is a `sent` or `working` entry for it
  in the page's `presses`.

relay's refusals of a press (-32000), shown as they are:

| message | when |
|---|---|
| `press needs seen: the card's rev when you read it.` | no `seen` |
| `Card 1840 has changed since rev 1852. Read the card again before you change it.` | `seen` is older than the card's rev |
| `Nothing on card 1840 is a button with that id.` | no Button has that id at this rev |
| `steward has not yet taken up your last press of that button.` | the memo of the last press of it is not yet closed |
| `Nobody keeps card 1840 now, so a press would tell no one.` | the card's owner is the operator, a role that was removed, or a role that is now public |
| `Card 1840 is archived. Restore it first.` | the card is archived |

A role changes its surface with `data` (`path`, `value`, `seen`), which
writes one path of the data model or, with a null `value`, removes what
is there, and with `components` (`components`, `seen`), which replaces
every component. A client may send them too, as the operator. relay
checks the result against the catalog before it records anything, and
its refusal says what to change.

## A message's wire form

Like a card, a message uses string keys and is ready to show: hidden
characters are shown as `\u{XXXX}`, refs read as words, and text an
outsider may have written has its links broken, with `"outsider": true`
beside it. `links` and `linksLeftOut` are the live links the message's
text holds (see Live links). No text is stamped: a role's message that drew on outside
text carries `"drewOn"`, one line to show once, such as `"Drew on: the
web page office-holidays.html"`. An item may carry `"link"`, a link relay
built itself (a GitHub item's), to show as a live link. Nothing internal
is sent: no role, no origin and no label names.

```json
{"id": 2207, "kind": "note", "urgency": "normal", "at": "2026-10-26T14:03:00Z",
 "rev": 2209, "thread": 2207, "inReplyTo": null,
 "subject": {"text": "Draft ready: spring concert email", "outsider": false},
 "sections": [{"items": [{"text": "It is in your Hear Here drafts.", "outsider": false,
                          "refs": ["[[doc:hear-here/spring.md]]"]}]},
              {"list": true,
               "items": [{"text": "[Venue]", "outsider": false, "refs": []}]}],
 "deliveries": [{"channel": "mail", "status": "delivered"}],
 "replies": [{"id": 2230, "at": "2026-10-26T15:10:00Z", "channel": "mail",
              "text": {"text": "The Old Hall, please.", "outsider": false}}]}
```

An item a daily note numbers carries `"action": {"op": "revert" |
"dismiss", "n": int, "done": null | "reverted" | "dismissed" |
"declined"}`: what the operator can do with it through
`_relay/messages/act`, by `n`, and whether it was done, from this note or
any other that has the same item.

`kind` is `note`, `alert`, `digest` or `reply`; `urgency` is `low`,
`normal` or `high`. A section may have a `heading`, in the same form as
`subject`. `rev` is the seq of the last event that changed the message
(its creation or a delivery). `deliveries` lists the configured channels
it was routed to, each `pending`, `delivered` or `failed`; the client
channel is not listed, since every message is the client's. `replies` are
the operator's own answers to the message, verified by the channel they
came through (an email reply from their address that passed DKIM), oldest
first; a reply also changes `rev`.
