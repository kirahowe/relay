# Keep comments in :calendars when /setup ticks every calendar

## Context

Codex round 2 on relay#474: ticking every calendar removes `:calendars` (relay reads no key as all, including ones added later), and the comments inside that vector go with it (settings_edit.clj, set-vector's caller). The review shows them as removed lines. Same kind of finding as round 1's, so the loop stopped; options are to keep the comments as a `;;` block or to write the vector explicitly.

## Acceptance criteria

- [ ] 

## Plan

## Log
