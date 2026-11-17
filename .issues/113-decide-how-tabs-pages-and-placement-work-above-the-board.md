# Decide how tabs, pages and placement work above the board

## Context

Sent by the relay-macos session on 2026-11-14, through the coordinating
session. The text is that session's own.

Part of relay#93. A2UI describes the inside of one surface. Kira's
picture of the app has more in it. Her words in the relay-macos session
on 2026-11-14: "it opens like a simple chat, but then as you use it the
UI emerges all around. tabs, pages, widgets on those, whatever."

relay has one board, a single list of at most 30 active cards. Nothing
says which surface is a page, which is a widget on a page, or where a
client puts either. If each client decides for itself, the Mac app, a
phone and relay-tui will show three different apps. So the arrangement
should be relay's, kept in the log, and every client draws it. It also
has to stay apart from the client's own frame, which no role draws.

## For Kira

- What are the units: a page, a tab, a widget on a page?
- Who places them: a role, you, or a role with your yes?
- What does a narrow client such as relay-tui show?

## Acceptance criteria

- [ ] Kira has decided, and the decision is recorded here and in
  relay#93.
- [ ] The work that follows from it has issues.

## Plan

## Log

- 2026-11-17, triage P0 (product): dropped as answered. Decision 2 in docs/plans/app.md settles the units (a page first, placement as a value), who places (the agent; Kira reorders or removes) and what relay-tui shows (PAGES in the sidebar, the page in the main area). P1 builds it and P6 adds places.
