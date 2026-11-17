# Settle the waking memo with one call relay checks, not a sequence the model remembers

## Context

Filed by triage's architect on 2026-11-17.

The decision at fault is that a wake's end is a sequence of separate,
optional tool calls (`memo_send`, `memo_close`, `memo_block`, the
journal). The shared instructions describe the order in prose, and
relay does not check that the memo the role was woken for ends in a
state that fits what happened. Each eval that looks at the end of a wake
finds the model getting the sequence wrong in a different way:

- relay#49: before a held act call, Haiku drops the journal, and
  sometimes `memo_close`.
- relay#39: a clerk that could not do a booking closes the memo instead
  of blocking it, so the dead-letter path never sees it.
- relay#38: the hub memos the operator about a request it cannot finish
  and also blocks its own memo, so Kira's phone gets two notifications.
- relay#90: since B12b, the replied and resolved graders fail on four
  cases. The issue reads that as the role no longer ending its wake by
  answering or closing the memo it was woken for.

relay#30 (closed) already has relay write the cut-short journal entry
itself, so relay owns part of the end of a wake today.

This also matters for P3. Recall ranks closed memos with their outcomes,
so a memo closed with the wrong state or no outcome becomes a wrong
answer later.

## Options

1. One settling call. A wake settles its memo with one call that takes
   the disposition (done with an outcome, blocked with a reason, or
   waiting on a held act) and the journal line together. relay refuses a
   disposition that contradicts the wake: done while the role told
   someone it could not do the job, or a block after the same role
   already memoed the operator about the same memo. relay derives the
   notifications from the disposition, so one stuck request reaches the
   phone once. If the wake ends unsettled, relay records it as left
   open, which is a state the dead-letter path sees. This removes the
   class. It costs a tool change, changes to resources/AGENTS.md and
   the spec, and a rerun of the eval suite against the baseline.
2. relay defaults. Keep the calls, and let relay settle what is left at
   the end of a wake: block a memo left open with "left open", write a
   journal stub as relay#30 does, and drop a second notification for
   one memo. This is cheaper and leaves prompts alone, but a wrong
   choice (relay#39's close) still goes through.
3. Prompt and grader fixes per case. This is cheapest, but each model
   and each prompt change can bring the class back, as relay#90 suggests
   it did.

relay#90 should still find its cause first. The plan's P3 needs the
whole suite back before `bb eval --compare`, and this issue does not
block that bisect.

## Acceptance criteria

- [ ] An option is chosen, with the reason recorded here.
- [ ] A memo the role was woken for cannot end a wake in a state that
  contradicts what the role did, and a test shows it.
- [ ] relay#38, #39 and #49 are closed by it, or their eval cases pass at
  the baseline.

## Plan

Related: relay#90, relay#30.

## Log

## Seen again

- 2026-11-17, phase P3: Deferred note. relay#154 and the relay#152 link-safety refactor are untouched, as scoped in phase P3.
