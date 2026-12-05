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

- [x] Bugs 1 to 5 are fixed, each with a test that would have caught it.
  - Receipt: relay usotrwxv and lwyqzrtk, relay-tui zmnpquxu; the tests are in the log; bb test and make check pass.
- [x] Rough edges 6 to 11 are fixed or dropped with a reason.
  - Receipt: relay usotrwxv and unqtnuok, relay-tui zmnpquxu; item 10 was dropped, with the reason in the log.
- [x] Item 12 is put to Kira.
  - Receipt: Kira agreed on 2026-12-05 to keep it; see the log.
- [x] The copy items are fixed.
  - Receipt: relay usotrwxv and lwyqzrtk; settings_test checks the new wording.

## Plan

## Log

- 2026-11-26: Filed from the stand-in walk after landing relay#474.
- 2026-11-26: Fixed in relay (usotrwxv, unqtnuok, lwyqzrtk) and
  relay-tui (zmnpquxu):
  - Bug 1: clearing every calendar and list is now Turn off, reviewed
    like it, so the refusal and its missing Back are gone. Any problem
    on a body that scrolls now takes relay-tui's hint row.
  - Bug 2: Back on the review returns to the calendars with the
    selections kept.
  - Bug 3: a source relay has never polled is polled at the next tick
    (`ingest/poll?`), and the calendar tool reports no events before the
    first read. README updated.
  - Bug 4: Saved says Turn off takes the tools away at once. A call to a
    lost calendar or reminders tool says access is off and not to retry.
    The role instructions say to point to /setup.
  - Bug 5: a section an edit empties is written `{}`. It is only
    collapsed when the edit removed something, so a file already holding
    an empty multi-line `:ingest` is left alone (a property test caught
    that).
  - Items 6, 8, 9 and 11, and the copy items, are fixed. Item 7: the
    hints are shorter and the scroll keys are named on the markers.
  - Item 10 was dropped. A `/setup` line in the `?` overlay pushed the
    top key rows off a standard terminal. The sidebar's `Settings
    /setup` line and the slash hint already show it.
  - Not done: `/nope`'s note wraps a lone `//` at 120 columns. Minor; filed as relay#495.
- 2026-12-05: Kira agreed to keep item 12 as it is for now: the
  reminder-lists screen still asks for lists that aren't shared and
  selects none by default. Shared lists are for relay#481 to handle.
