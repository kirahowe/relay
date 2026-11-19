# P2i: threads (decision 15)

relay (workspace p2i) and relay-tui (workspace p2i). Data and wire tier, so
the full loop. The model call that names a conversation goes through the
harness with a stand-in script in tests; no test calls a live model.

## relay

- A role keeps several conversations open, each a chat wake with a session of
  its own, up to eight (`core/max-open-conversations`). Choosing a role opens
  its latest (`core/open-conversation`). The role still takes one turn at a
  time: a turn in one conversation waits for another's, as it waits for a
  wake.
- The hub knows each conversation by a key: its role's id for the first, and
  `role#n` for another. `session/new` with `_meta relay/new` opens one of its
  own, and without it attaches to the latest. The effects and events that
  name a conversation carry the key under `:role`, so the first conversation
  of a role is wired as it always was.
- `relay.threads` (pure) lists every wake of an active role as a thread: a
  conversation, or a task (any other wake) that says who asked from its first
  memo (a role, a routine, the operator, an outside sender) and takes its name
  from the memo's subject or the routine's name. `_relay/threads`,
  `_relay/threads/changed`, `_relay/threads/read` and `_relay/threads/reopen`
  carry them. Names reach a client as `text/safe-line` of the labels they
  carry; a transcript's texts are made inert (`text/conversation-text`) when
  its wake's labels say it may hold outside text, and always while it runs.
- Naming: after a conversation's first turn the hub asks once for a name
  (`:name-thread`). `relay.thread-files/name-conversation!` makes one harness
  run with no tools, from the first message and reply, and records
  `thread/named` with the labels the session could hold. A failed or empty
  run names nothing and is not asked again.
- Retiring is `relay.threads/retired?`, a pure function of a thread and the
  clock: 14 days with nothing running. `thread/reopened` counts from then.
  Nothing is deleted; property tests cover the rule, that the same threads are
  listed whatever the time, and that reopening brings every thread back.

## Judgment calls

- Reading a thread is a new method, `_relay/threads/read`, not part of the
  roster, because a transcript can be long and a task has no session to
  replay through.
- A conversation that ended, or one that retired, is read, never carried on.
  agentloop can load an old session, and relay turns that off
  (`new_sessions_only`) so no conversation carries on another's history or
  labels. Turning it on changes what a label means, which is Kira's to decide.
- The roster's `conversation` stays: it is the role's latest live one, which
  is what choosing the role opens.
- Tasks retire by the same rule as conversations, so a routine does not pile
  up in the sidebar forever. Decision 15 says every thread is shown for now;
  a retired task is under "older" and opens as any other.
- A role's conversation process is not stopped when its thread retires. The
  service restart ends it.
