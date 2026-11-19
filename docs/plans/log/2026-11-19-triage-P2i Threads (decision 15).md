# 2026-11-19 triage after P2i, threads (decision 15)

This is triage over the inbox after P2i: many conversations per role,
tasks for memos and routines, auto-naming and retiring in relay, and the
grouped sidebar and read-only thread view in relay-tui. P2i is committed
in the workspaces relay.p2i and relay-tui.p2i and has not landed on
main. The architect ran first. This entry records product's placements.
The plan is docs/plans/app.md.

Kira's answers that led to decision 15: many conversations, started by
her, with a way to reap old ones so they don't pile up forever;
read-only threads for work a role does on its own, not called chats or
conversations; every thread visible for now; names given automatically,
as Claude Code names a session.

## The architect's shared causes

- relay#421 (new). P2i laid threads over the earlier model of one live
  conversation per role (relay#62, #63, #65), and the two models are
  joined only by session id. relay.threads makes the list from the log
  alone, the hub keeps the processes and the cap, and
  `compute-threads-wire` overlays the hub only for threads the log calls
  live, working out `retired?` a second time. Retire and reopen are log
  events that never touch a process. relay-tui keeps both models as well
  (`h.Threads` beside the roster, `LiveConv`'s fallback, its own
  `Thread.Live()`, fake `ThreadSession` views), and its chrome reads the
  roster conversation. relay never says whether a thread takes input, so
  each client works it out, against decisions 9 and 15. Symptoms
  (blocked on it): relay#401, #397, #418, #415, #394, #399, #403, #396.
  Related: #402, #412, #420, #417. Options: (1) one thread model owned
  by relay, where each wire thread says from the hub's process table
  whether it takes input, relay answers "new conversation" itself, and
  retiring stops an idle process; (2) make the overlay honest and keep
  two models; (3) fix each symptom where it is.
- relay#152 (existing, ready P1). Shown text is made safe per channel,
  with two link-breaking functions in two repos. Symptom: relay#400
  (relay-tui wraps an ended conversation's message before defanging
  it, so a broken link runs past the bubble). #400 is blocked on #152.

## Guarantees the architect named

- relay#390: decision 14, no data loss through `relay undo`. A write
  that lands before a later step fails is recorded `:failed`, the role
  is told nothing was written, and undo refuses. The original is still
  in edits/N/original. Placed now.
- relay#389: decision 14's split by task. The `:edit` config check reads
  only static labels, so a role with an envelope mail tool gets `:edit`
  at load. The write-time backstop still refuses the write. Placed now.
- relay#388: the threat model's links that carry data out. A written
  workbook can hold HYPERLINK or WEBSERVICE formulas, external links,
  macros or DDE strings. It needs an injected `:edit` role, so it is
  unlikely, but it is in scope. Placed now.
- relay#404: labels travel with text. A role seen in relay.week only
  through naming rows gets no labels, so its line is never defanged.
  Nothing leaks today. Placed now.
- relay#412: nothing broken. It is held because resuming a reopened
  conversation's session changes what a label means, which is Kira's
  call (relay's AGENTS.md, What needs Kira). The task said to place
  every named guarantee now. I left this one in the inbox instead, as a
  question for Kira, since placing it ready would decide it for her.
- relay#414: checked on relay.p2i. `core/spend-rows` counts
  `:naming-spend` beside the wakes, and both relay status and the
  80%/100% budget warnings read `spend-rows`. The naming cost is
  counted everywhere the budget is enforced. Only the week's text report
  lacks its own line for it (#410). The guarantee holds, so it is
  placed later.

## Placements

### Now (ready, P1)

- relay#421, option 1: decision 15 is what Kira asked for, and its
  symptoms are what she would hit the first time she uses it (decision
  7): #401 opens a thread to nothing, #397 fills the cap with empty
  conversations, #399 and #396 say the wrong thing, and #403 offers
  typing on a read-only task. Decisions 9 and 15 already say relay owns
  the threads and no client works data out from its screen, so option 1
  is what the locked decisions mean. Options 2 and 3 leave relay-macos
  and iOS to repeat the join. Data and wire, so the full loop.
- relay#390: a guarantee as above.
- relay#389: a guarantee as above.
- relay#388: a guarantee as above.
- relay#404: a guarantee as above. The fix is small.
- relay#420: Kira's first message disappears from a new conversation
  while the reply arrives, which she would see on every new
  conversation (decision 7). It may share #421's cause, the session
  re-keying, so check it there first.

### Later (ready, P2)

- relay#398: at 80 columns an auto-name is cut to about 15 characters
  and the full name shows nowhere, which blunts the naming Kira asked
  for. Take the title from the thread, after #421.
- relay#419: a task opens at the system block, so it reads as relay's
  internals rather than what the role was given, did and sent back.
- relay#417: the first screen gives no hint which key comes next.
  Decision 16 replaces that screen in P4, so fix it there.
- relay#408: a running task grows only when the agentloop file does.
  Streaming would show sooner what a helper is doing, which was the
  reason for decision 15.
- relay#405: a flaky render property test that rapid then persists, so
  every later gate fails. Fix it when convlayout.go is not being changed
  live.

### Later (ready, P3)

- relay#414: the naming cost is counted (above). Keep the role's own
  model, as Kira asked, and add a cheaper naming model only if the spend
  data shows it matters.
- relay#410: a separate naming line in the week's text report. The cost
  is already in status, the warnings and the totals.
- relay#391: an undo offer on a write stuck in writing is always
  refused. Cosmetic; goes with #390.
- relay#402: reopen writes an extra event for a thread that isn't
  retired. Harmless in an append-only log; fold it into #421 if that
  work touches reopen.
- relay#406: week events go to a role's latest open conversation. It
  matters for reading the report, not for anything in relay-tui.
- relay#407: older threads past 200 per role are unreadable. With
  14-day retiring that is far off for one person.
- relay#393, #395: code tidiness Kira never sees.

### Dropped

- relay#413: decided. Tasks keep the 14-day rule. Kira doesn't want
  threads accumulating forever, and "every thread is shown, routines
  included" is about which threads are listed. A retired task stays
  readable under older.
- relay#416: decided. Keep the sidebar width, since relay-tui targets
  80x24, and #398 puts the full name in the main box title.
- relay#411: the relay-tui P2i commits exist now in relay-tui.p2i
  (xrqxyvtw, msyuzksz). Landing them with relay's is the coordinator's
  step at the phase end.
- relay#409: a note, not work. For whoever lands relay-tui.live: expect
  small hunks in internal/render/hub.go (hubConv, hubStatus, hubKeys,
  hubLegend, rolesPanel).
- relay#370: Kira answered on 2026-11-19 (keep the list), and the list
  is what P5a built. No work is left.

## Questions for Kira

- relay#412: may a reopened conversation resume its session, carrying
  its history and labels? Recommendation: keep it read-only, with `n`
  starting a new conversation, for now. Under #421 option 1 the answer
  is one field the thread carries, so changing course later costs only
  the resume path and restoring the session's labels before any text is
  shown.

## Next

Land P2i on main in both repos (relay.p2i and relay-tui.p2i) so Kira
can try threads, then dispatch relay#421 option 1 under the full loop,
checking #420 and #402 inside it. The decision 14 guarantees (#390,
#389, #388) go with P5a's next run, and #404 is a small fix that can go
with any relay phase.
