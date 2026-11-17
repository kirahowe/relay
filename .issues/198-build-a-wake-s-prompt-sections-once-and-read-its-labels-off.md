# Build a wake's prompt sections once, and read its labels off them

## Context

Filed by the architect in triage after P3. Paths are as of the P3
workspace (relay.p3).

The decision at fault: `core/wake-labels` works out a wake's labels by
calling each prompt section's function again (`prompt-notes`,
`prompt-skills`, `prompt-journal`, `prompt-fact-topics`, `prompt-recall`,
`prompt-cards`), and `dispatch/wake-request` calls the same functions a
second time to build the prompt. The prompt and its labels are two
derivations from one state, not one value. That was cheap while every
section was a lookup. P3's recall section ranks the whole store with
BM25, so the duplication now costs a ranking per call:

- `decide` for `wake/started` calls `wake-labels` (core.clj:2340), which
  ranks once, against the state before the wake starts.
- `wake-request` calls `wake-labels` (dispatch.clj:113) and then
  `prompt-recall` for the prompt (dispatch.clj:141), so it ranks twice
  more, against the state after.
- `store-prepared!` calls `wake-labels` again when the wake ends
  (dispatch.clj:319).

Symptoms:

- relay#188: the same recall query is ranked twice per wake (once for
  labels, once for the prompt), and the hit's ref is built in `tools`
  while the hits come from `core`.
- relay#192: `wake-labels` and `decide` rank the whole store every time
  they run, which will grow with the store.

I3 says a wake's labels include the union of the hits put into its
prompt. Today that holds only because `wake-request` passes the same
state value to both calls and ranking is deterministic. The label check
in `decide` runs against an earlier state than the prompt is built from,
so a store write between them can change which hits the prompt shows.
For a public role that is safe, because `recall-items` filters to public
items before ranking. The invariant should not rest on two separate
calls agreeing, though, and each new section that depends on the store
adds the same hazard.

## Options

1. One pure `wake-context` (state, config, wake) that returns every
   section with its items and their labels. `prompt/wake` renders from it,
   `wake-labels` is the union of its labels, and `decide`'s public check
   and `store-prepared!` read the same function (or the context the wake
   recorded). Each section is computed once per call site, and the prompt
   and its labels cannot disagree, because one is read off the other. This
   removes the class. Cost: a refactor of `wake-labels`, `wake-request`
   and the prompt functions, plus a property test that the labels equal
   the union of the rendered sections' labels. About a day.
2. Compute only the recall hits once in `wake-request` and pass them to
   both the prompt and a `wake-labels` that takes them as an argument,
   with `hit-ref` moved into `relay.refs` (relay#188's own fix). Cheap,
   about an hour, but the other sections keep the two-derivation shape,
   and `decide` still ranks on its own.
3. Memoize `recall` on (state, role, query). This removes the repeated
   cost (relay#192) without touching the structure. Cost: a cache keyed
   on a large state value, and I3 still rests on the calls agreeing.

Recommendation: option 1. relay#189 (recall into its own namespace) is a
natural part of the same change.

## Acceptance criteria

- [ ] A wake's prompt and its labels come from one value, and a property
      test checks that the labels are the union of the labels of what the
      prompt shows (I3).
- [ ] Recall is ranked once per wake-request.
- [ ] relay#188 and relay#192 are closed by this change or re-scoped.

## Plan

## Log

## Triage after P3 (2026-11-17)

Later, P2. Option 1 (one pure wake-context), with relay#189 folded in. I3 holds today because the calls see the same state and rank deterministically, so nothing is broken, but each new store-backed section adds the same hazard. Do it before another such section lands.
