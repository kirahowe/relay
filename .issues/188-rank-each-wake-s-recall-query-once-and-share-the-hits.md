# Rank each wake's recall query once and share the hits

## Context

Kind: minor (lens: architecture). Came from phase P3.

File: /Users/kira/code/projects/relay.p3/src/relay/dispatch.clj

Item as reported by the P3 session:

dispatch calls core/prompt-recall and then assocs :ref via tools/hit-ref, so the ref format lives in tools while prompt-recall is in core and is called a second time inside wake-labels. The same query is ranked twice per wake (once for labels, once for the prompt). Fix: Optional: compute hits once and pass them to both consumers, or move hit-ref into relay.refs so core and prompt can build refs without tools.

## Acceptance criteria

- [ ] 

## Plan

## Log
