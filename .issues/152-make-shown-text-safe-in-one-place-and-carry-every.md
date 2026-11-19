# Make shown text safe in one place, and carry every followable address as data

## Context

Filed by triage's architect on 2026-11-17.

The decision at fault is how relay makes shown text safe. Text is
rewritten for whatever reader might parse it: dots and schemes are broken
so that a link finder will not follow them, and Markdown is escaped so
that a Markdown renderer will not make a link. Each channel and each
field does this on its own:

- two breaking functions in two repos, `relay.text/defang` (cards,
  messages, ready items) and relay-tui's `render.Defang` (conversation
  text), with different rules;
- per-field lists of what is sent whole (`kept-update-keys` and
  `inert-tool-content` in `relay.hub`, from relay#134);
- methods that send text raw because nobody listed them
  (`_relay/resolve`, `_relay/roles` labels, role reads);
- a mail channel that still ends in text, so a phone app's own finder
  decides what is followed.

Every rule here is a guess about a reader's parser, and readers differ.
Kira has said relay should never design around undocumented behaviour
it has reverse engineered (relay#121, 2026-11-15).

The symptoms open now:

- relay#126: relay-tui's `render.Defang` leaves `https:/x.pl` and
  `https:evil.test` whole. relay's half was fixed, but the two functions
  have drifted.
- relay#135: a tool call's `locations` is on the kept list. Nobody knows
  what Agmente does with an address there.
- relay#140: `_relay/roles` sends a source label holding an outsider's
  address as a raw string.
- relay#57: `_relay/resolve` and role reads return contaminated text with
  hidden characters and live addresses.
- relay#117: mail depends on Proton Mail's link finder, which nobody has
  run.
- relay#138: relay-tui finds relay's broken forms in the Markdown source
  by text search, so the result is wrong in code blocks and tables.
- relay#139: relay escapes Markdown for a client that does not read the
  escapes.

Recently closed, from the same cause: relay#94, #95, #104, #118, #120,
#124, #125, #130, #134 and #136. Several of these ran to the three-round
review limit (relay#150 counts them).

relay#118 already carries a live link as data beside inert text, and
relay#134 already breaks every string in an agent's update unless its
key is listed. The structural step finishes that design.

## Options

1. One boundary, one function. Every string relay sends to any client,
   on every method, passes one function in relay at the wire, and a
   field is sent whole only when the protocol types it as data, not
   text. relay-tui's `render.Defang` goes, and relay-tui draws what relay
   sent. An address a client may follow arrives only as data (relay#118's
   list, with spans so that no client searches text), and the client
   follows only that. Mail gets an HTML part whose anchors are exactly the
   listed links, so no finder decides. This removes the class for outside
   text: one rule to review, one fuzz, and no per-field list. It costs an
   audit of every method's strings, the relay-tui deletion with its
   tests, and the mail change, which departs from relay#118's "still
   text/plain".
2. Option 1, and treat all shown text as inert, outside label or not.
   This is relay#119's second rule. Every address, a role's own included,
   is broken in text and listed as data with where it came from. That also
   removes the finder problem for trusted text. It changes what having no
   outside label means for what is shown, so it is Kira's decision
   (relay#119).
3. Keep per-site rules. Fix relay#126, #135, #140 and #57 one at a time,
   and run Proton Mail for relay#117. This is cheapest per issue, but the
   history above says each fix's review finds the next shape.

## Acceptance criteria

- [ ] An option is chosen, with Kira's answer to relay#119 if option 2.
- [ ] One function in relay decides what every shown string becomes, and
  no client has a breaking function of its own.
- [ ] No method sends a string a client may show that has not passed it.
  A test walks every method relay answers.
- [ ] The open symptoms above are closed by it or shown moot.

## Plan

Related: relay#119, relay#121, relay#118, relay#134, relay#150.

## Log

- 2026-11-17, triage P0 (product): placed now (ready P1). It holds the open guarantee breaks relay#126, #57, #117, #135 and #140, and P3's recall feeds closed memos, journals and docs into wake prompts through the raw path #57 names. Recommend option 1; option 2 waits on Kira's answer to relay#119.

## Seen again

- 2026-11-17, phase P3 (decision): Recall reaches into prompts and read results as raw text, as the journal tail does. An outside memo body or outcome, labelled contaminated, can now appear in a later wake's prompt together with its labels. I left it alone per relay#152 and note it for that issue.
- 2026-11-17, phase P3: Deferred note. relay#154 and the relay#152 link-safety refactor are untouched, as scoped in phase P3.

## Triage after P2 (2026-11-18, architect)

relay#219 is another symptom, so it is blocked on this issue.
relay-tui's render/cardrefs.go escapes Markdown specials in a card ref's
title so a Markdown reader will not make a link, but the renderer draws
that text raw, so the backslashes show. It is the per-reader escaping
this issue replaces.

- 2026-11-19 (architect, P2i triage): relay#400 joins as a symptom. relay-tui wraps the operator's message in an ended conversation before render.Defang breaks its links, so the broken link runs past the bubble. Text relay sent already safe would leave the client only wrapping.
