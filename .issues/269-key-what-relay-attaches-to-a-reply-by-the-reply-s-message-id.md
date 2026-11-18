# Key what relay attaches to a reply by the reply's message id

## Context

Filed by triage's architect on 2026-11-18, after P2b.

The abstraction at fault is how relay ties what it adds to a reply
(cited references, displays, a reference's title and status) to that
reply. Each one is attached to the conversation or the session instead,
and the client is left to pair them with replies:

- `relay/refs` is put on the message chunk that completes a reference,
  using one open tail per conversation (`[:convs role :ref-tail]` in
  src/relay/hub.clj). The tail is not keyed by the chunk's messageId.
- `_relay/items` answers with the whole session's displays, newest
  first, with nothing saying which reply each came from.
- A reference arrives as a bare `[[kind:id]]` string, and the client
  sends `_relay/resolve` once per reference for its title and status.

Decision 9 puts a reply's cited references under that reply, and says a
client never works out relay's answers from what is on its screen.
Pairing refs and displays with replies is that kind of guess, and every
new client (relay-macos, an iOS app) would have to repeat it.

Symptoms:

- relay#248: a reference split across two messages is listed under the
  second, whose words never contain it.
- relay#251: the items under the latest reply are the session's displays,
  not that reply's.
- relay#252: titles and status take one round trip per reference.

Related: relay#199 and relay#180 (drawing card references in replies),
relay#152 (shown text and followable addresses carried as data).

## Options

1. A reply record. relay keys everything it attaches to a reply by the
   reply's messageId: the ref tail is per message and resets when the id
   changes, each display names the message it was shown with, and
   `relay/refs` carries each ref with its title and status already
   resolved. A client draws what is under a reply from one record. This
   removes the class. It costs a change to `link-line`, the items answer
   and the refs field, docs/client-protocol.md, and relay-tui's reader,
   plus the chunk-split property gaining message boundaries.
2. Key only the tail and the items by messageId, and keep `_relay/resolve`
   per reference. This is cheaper and fixes #248 and #251. The round trips
   stay, and each client still assembles title and status itself.
3. Fix each symptom. relay#248 is a reset on a new messageId, and relay#251
   a client-side filter by time. That filter is the client inference
   decision 9 rules out.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2b (2026-11-18, product)

Now (P1), option 1. It holds relay#251, which breaks decision 9: today a client can show a reply's displays only by pairing items with replies itself. Option 1 is the one where relay sends each ref already resolved, so a new client implements nothing twice.
