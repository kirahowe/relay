# Ship vetted connection profiles for well-known services

## Context

Kira, 2026-11-26: placed in the general-availability epic, relay#137,
after the generic path (relay#485, relay#486) works.

Someone who installs relay cannot be asked whether a tool is `edit` or
what labels its output needs (relay#116). For services many people
use, such as GitHub, Gmail or Raindrop, relay could ship a profile as
data: the connection's kind, its tools and their classes, the
credential scope to ask for, and the domains it reaches. A profile is
a starting point the person still confirms in `/setup`. One-off local
tools keep the generic path.

## Acceptance criteria

- [ ] A profile is data, read by the same code as a connection the
  person describes, with no service-specific code.
- [ ] A profile's classes and labels are never looser than what the
  generic path would propose for the same tool.

## Plan

Part of relay#137.

## Log

- 2026-11-26: filed from the conversation in which Kira set decision 19.
