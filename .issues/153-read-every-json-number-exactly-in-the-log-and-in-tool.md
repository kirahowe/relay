# Read every JSON number exactly, in the log and in tool results

## Context

Filed by triage's architect on 2026-11-17.

The decision at fault is that relay#58's strict dialect fixed names and
duplicates for every reader but left numbers to each decoder. Two
readers still turn a JSON number into a binary float:

- relay#82: `relay.log` reads each event with cheshire's `parse-string`,
  so a decimal comes back as a double. State replayed from the log can
  then differ from the state relay decided. relay#79 worked around it for
  holds by keeping the input as JSON text.
- relay#59: agentloop decodes an MCP tool's `structuredContent` into
  `any` without `UseNumber`, so an integer above 2^53 reaches the model
  rounded.

relay#52 (closed) fixed the same thing for one screen in acp-tui.
relay#61 replaces acp-go-sdk's `encoding/json` v1 decoding, the third
decoder in the path, and keeps raw JSON so numbers stay exact.

The plan makes this matter soon. P5's settings edits must round-trip
(I5), so the config reader joins the list.

## Options

1. Put numbers in the dialect. The shared strict table
   (`testdata/strict-json/cases.jsonl`) gains cases for integers above
   2^53 and long decimals. Every strict reader in relay, agentloop and
   relay-tui must return them exactly: bigdecimal and bigint in relay,
   and `json.Number` or json/v2 in Go. Then every place that compares a
   number from the log with one computed in memory (spend, costs, the
   replay tests) is audited for `(= 1.0M 1.0)`. This removes the class,
   and the table keeps it removed. It costs that audit and the
   agentloop change, which relay#61 overlaps.
2. Keep the text where exactness matters. Any value relay may compare or
   show exactly is kept as JSON text beside the parsed value, as holds
   do. This is cheaper, but each new field needs someone to notice it.
3. Refuse at the screen. The strict screen refuses any number a double
   cannot hold exactly. This is simple, but a correct tool with large
   ids stops working.

## Acceptance criteria

- [ ] An option is chosen, with the reason recorded here.
- [ ] The shared strict table has number cases, and every reader passes
  them, if option 1.
- [ ] relay#82 and #59 are closed by it.

## Plan

Related: relay#58, relay#61, relay#52.

## Log

- 2026-11-17, triage P0 (product): placed now (ready P1). It holds relay#59, which triage judged to break a guarantee (a rounded id can address a different record), and P5's I5 round-trip needs exact numbers. Run it after relay#152.
