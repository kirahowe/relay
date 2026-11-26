# Fix the rough edges a walk through /setup found

## Context

After `/setup` landed (relay#474), an agent standing in for Kira walked
the whole journey on the staging relay. It used relay-tui at 80x24,
120x40 and 200x50, and turned access on, changed it and turned it off.
Kira asked to land first and keep fixing afterwards. These are its
findings, most important first.

Bugs:

1. If you clear every calendar and list, the refusal appears below the
   last list item, out of view, so the key seems to do nothing. It also
   says "go back and choose Turn off", but the multi-select screens have
   no Back.
2. Back on the review returns to the first Calendar and Reminders screen
   and throws away the selections.
3. Right after Apply, the steward answered "No events on your calendar
   today", because relay had not read the calendar yet. relay polls
   every 15 minutes, and the tool said so but still added "No events."
   The Saved screen says "every few minutes".
4. Turn off removes the calendar and reminder tools at once, but the
   Saved screen says roles lose them in their next conversation. The
   steward then described the missing tool as an outage.
5. Turn off leaves an empty `:ingest {` / `}` in relay.edn, and the
   review shows the `}` as an added line.

Rough edges:

6. Saved says open conversations keep their tools, but not how to start
   a new one.
7. At 80 columns the key row of the multi-select screens cuts off
   `esc closes`.
8. The hint says `a selects all` even when everything is selected, where
   `a` clears all.
9. On a Change, the review shows bare titles with no context line saying
   which list they belong to.
10. `/setup` is missing from the `?` keys overlay.
11. The error for a missing or public main role asks the user to reason
    about roles, and doesn't say what to do.
12. The reminder-lists screen asks the user to judge sharing, and
    selects nothing by default. That's defensible, but raise it with
    Kira.

Copy:

- "Roles can't." on the first screen brings up roles for no reason.
- "relay will make these changes" is future tense.
- The screens switch between "Steward" and "the role".
- "treats everything it reads … as untrusted" is threat-model language.
- The too-soon note has an ambiguous "it".
- "sources" in the Turn off line is config jargon.
- After a Change, Saved doesn't say what changed.

## Acceptance criteria

- [ ] Bugs 1 to 5 are fixed, each with a test that would have caught it.
- [ ] Rough edges 6 to 11 are fixed or filed with a reason.
- [ ] Item 12 is put to Kira.
- [ ] The copy items are fixed.

## Plan

## Log

- 2026-11-26: Filed from the stand-in walk after landing relay#474.
