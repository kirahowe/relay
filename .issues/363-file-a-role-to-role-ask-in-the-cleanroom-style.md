# File a role-to-role ask in the cleanroom style

Kind: deferred.

## Context

Role-to-role ask in the cleanroom style (out of scope, to file as an issue).

Came from phase P5a, a role that works on your files (decision 14).

### Architect, triage after P5a (2026-11-19)

This is the structural issue for a class, not only a deferred piece.
Decision 14 names it: a role with `:edit` that needs an answer from
outside content asks another role, and the answer comes back the way
cleanroom returns one, as a typed value or an id for free text that only
Kira reads. Until it exists, the only channel between roles is a memo,
which is free text carrying its sender's labels. P5a had to choose
between letting outside text reach an `:edit` role and cutting it off:

- relay#375: memos that carry outside text are now refused for an
  `:edit` role, which also refuses every legitimate ask.
- relay#369: whether memos from contaminated senders may wake an `:edit`
  role at all. The refusal in relay#375 likely settles part of it, so
  check #369 against P5a's `decide* :memo` rule.
- relay#370 (related, not blocked): P5a refuses `:edit` to the
  dead-letter handler, roles with `:may-add` and the daily-note writer,
  because each reads other roles' free text. The ask removes the need
  for an `:edit` role to read that text, but not for the dead-letter
  handler, so #370 still needs its own answer.

Options:

1. The ask as decision 14 describes it: a role sends a question with a
   result schema to a named role, and relay returns either a value that
   passes the schema (numbers, dates, enums, short ids) without outside
   labels, or an id whose text only Kira can open. Memos with outside
   text to an `:edit` role stay refused. This removes the class. Cost:
   a new core command and event, the schema check, a tool on each side,
   eval cases, and an adversarial review, since it moves data across
   the split by task.
2. Hold such memos for Kira as ids rather than refusing them. Smaller,
   but every outside answer waits on Kira, and the role still has no
   typed result.
3. Keep the refusal (relay#375 as built) and answer relay#369 "keep it".
   An `:edit` role cannot use anything from outside.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P2), option 1, as decision 14 describes it. Organising the workbook Kira already has needs no outside text, so the ask blocks nothing yet. It becomes the next need once the books role should use statements from mail or the web. It is its own piece per decision 14 and needs the adversarial review.
