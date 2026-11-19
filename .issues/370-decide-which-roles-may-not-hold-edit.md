# Decide which roles may not hold :edit

Kind: decision.

## Context

I added :may-add roles, the dead-letter handler and the daily-note writer to the roles refused :edit, beyond the brief's list (web, mail, connection or MCP tool, untrusted mount). The reason is that all of them read other roles' writing. In your setup the steward is the dead-letter handler and may add roles, so it cannot also hold :edit. Say if you want a narrower list.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Left in the inbox for Kira (owner question in the P5a triage log). Recommendation: keep the list. The dead-letter handler, roles with :may-add and the daily-note writer all read other roles' free text, so giving one :edit breaks decision 14's split. The books role should be its own role, not the steward.

## Kira, 2026-11-19

Keep the list. The finance role is its own role, coordinated by the steward (see #385).

## Triage after P2i (2026-11-19, product)

Dropped: Kira answered on 2026-11-19 (keep the list), and the list is what P5a built. No work is left.
