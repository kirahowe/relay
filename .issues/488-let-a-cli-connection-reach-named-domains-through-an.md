# Let a CLI connection reach named domains through an allowlisting egress proxy

## Context

Kira, 2026-11-26: placed in the general-availability epic, relay#137.

relay#485 connects a CLI with no network at all. Many CLIs need it
(`gh`, a service's own CLI). The house's container offers only
`--network none` or open, so reaching some domains and not others
needs a proxy that allows the domains the connection names and refuses
the rest. A remote runner such as a sprite enforces this itself
(relay#487).

For a CLI with network, a sandbox does not stop it acting through its
own credential, so this issue also needs scoped credentials (relay#115),
such as a read-only token. Classifying its commands is then a second
line of defence, not the main one. What a networked CLI returns is
outside text.

## Acceptance criteria

- [ ] A CLI connection can name the domains it may reach, and a test
  shows it cannot reach any other, including by IP address.
- [ ] Its output is outside text.
- [ ] `/setup` shows which domains a connection reaches and with what
  credential, before Kira's press.

## Plan

Part of relay#137. Threat-model work: full loop and an adversarial
review.

## Log

- 2026-11-26: filed from the conversation in which Kira set decision 19.
