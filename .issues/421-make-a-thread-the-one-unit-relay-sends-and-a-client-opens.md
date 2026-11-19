# Make a thread the one unit relay sends and a client opens, not a join of the thread list and the conversation roster

## Context

Filed by triage's architect on 2026-11-19, after P2i (decision 15).

The abstraction at fault is how P2i added threads. It laid them over the
earlier model of one live conversation per role (relay#62, #63, #65),
where a conversation is an agentloop process in the hub, keyed by its
session id. Both models are still there, and nothing joins them except
the session id:

- relay.threads makes the list from the log alone. A conversation's
  `:state` is `:live` when its wake's status is `:running`, and its
  `sessionId` is the last session the wake recorded, ended or not.
- relay.hub keeps the processes (`:convs`) and the cap of
  `core/max-open-conversations`. `compute-threads-wire` lays what the hub
  knows over the log's list, but only for a thread the log calls live, and
  it works out `retired?` again from the hub's clock.
- Retiring and reopening are log events (thread/reopened). Neither one
  touches a process, and starting a process never looks at the list.
- relay-tui keeps both too: `h.Threads`, and the older roster (`h.Roles`
  with its `Conv`, `h.Convs` keyed by session, `h.Ended`, `h.Current`).
  `LiveConv` looks in one and falls back to the other. `Thread.Live()` is
  the client's own rule (kind conversation and state live), a read-only
  view is a made-up session (`ThreadSession(id)`), and the chrome (the
  border note, the `i` hint, the empty-role line) still reads the roster
  conversation, not the thread.

So whether Kira can talk in a thread is never something relay says. Each
client works it out from kind, state and session id. That goes against
decision 9 and decision 15 ("relay owns the threads; relay-tui only shows
and navigates them"), and each surface gets a different part of it wrong.

## Symptoms

Open, blocked on this issue:

- relay#401: `sessionId` is sent for an ended thread. A thread the log
  calls live with no process behind it is attached, refused, and nothing
  is read. The error names another conversation's session.
- relay#397: n always starts a new process. Empty conversations fill the
  eight-process cap, and only X gets the slots back.
- relay#418: n's role is worked out from the client's cursor, and nothing
  says which role it is.
- relay#415: a retired thread's process keeps running, since retiring is
  a log fact and the process is the hub's.
- relay#394: `retired?` is worked out in two places, the list and the
  hub's overlay.
- relay#399: the empty-role line keys on the roster conversation being
  nil, so it says "No conversation with Steward yet" over two ended ones.
- relay#403: the `i` hint is offered on a read-only task.
- relay#396: the "Chats end when you close this" note is drawn on a task
  and on an ended conversation.

Related, not blocked: relay#402 (reopen writes an event for a thread that
is not retired), relay#412 (whether a reopened conversation resumes its
session: the decision stays Kira's, but under option 1 it becomes one
field), relay#420 (the first message is not shown while the reply
arrives; it may be the session re-keying of a new conversation, unchecked),
relay#417.

## Options

1. One thread model, owned by relay. Each thread on the wire says what
   the operator can do with it, from the hub's process table and not the
   log: whether it takes input, and a handle to attach only when there is
   a live process. relay answers "new conversation" itself (the role
   named by the request, an empty open one reused, the cap), and retiring
   stops an idle process no client is attached to. relay-tui drops its
   roster conversation, `Ended`, `LiveConv`'s fallback and `Thread.Live()`,
   keys every view on the thread id, and draws chrome from the thread's
   fields. Removes the class. Costs a wire change in relay and relay-tui
   and a rewrite of relay-tui's conversation state; data and wire, so the
   full loop. No backward compatibility is needed yet.
2. Make the overlay honest and leave the two models. The hub sends
   `sessionId` and `live` only when a process exists, and adds a
   `readOnly` field; relay-tui falls back to reading when an attach is
   refused and keys the chrome on `readOnly`. Fixes #401, #403, #396 and
   #399 for a smaller change in each repo. #397, #418 and #415 stay
   separate fixes, and every client still joins two lists.
3. Fix each symptom where it is. Cheapest per issue, and the next client
   (relay-macos, iOS) repeats the join and its mistakes.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2i (2026-11-19, product)

Placed now, option 1. P2i is the thing Kira asked for in decision 15, and its symptoms (#401 opens a thread to nothing, #397 empty conversations fill the cap, #399 and #396 say the wrong thing, #403 offers typing on a read-only task) are papercuts she would hit the first time she uses it (decision 7). Decision 15 says relay owns the threads and relay-tui only shows them, and decision 9 says no client works out data from its screen, so option 1 is what the locked decisions already mean. Options 2 and 3 leave relay-macos and iOS to repeat the join. Data and wire, so the full loop. Check #420 and #402 while in here, since they may go with it, and let #398's title come from the thread.
