# Make typing start and stop only when the operator asks, and show which it is

## Context

Filed by triage's architect on 2026-11-18, after P2b.

The abstraction at fault is relay-tui's typing mode. Whether a letter is
text or a command depends on that mode, and the mode changes as a side
effect of other keys: Enter on a role starts typing in its chat, while
Enter that saves a field moves to the next field and stops typing. The
screen shows the mode only in the status line, which reads the same in
every box, and the chat box's own hint can contradict it. So a letter
meant as text moves or sends, and a letter meant as a command is typed
and sent.

Symptoms:

- relay#184: after pressing 3 the operator is in MOVING, and the start of
  a message is taken as commands. Seen again in P2b on a form.
- relay#263: after Enter saves a field, "Wellcome Trust" typed into the
  next field left the page, opened the Clerk chat, and put "Trust" in
  Funder. The walk could not tell Roles from Pages by the mode line.
- relay#265: Enter on a role starts typing, and a stray j was sent to
  the Steward and later to the Scout as a message.

Related: relay#246 (the chat box hint ignores the typing state),
relay#261 (whether opening a role lands in typing, a question for Kira),
relay#266 (Esc then a letter read as alt, a terminal timing matter, not
this cause).

Decision 9 is fixed: hjkl move whenever she is not typing, landing on a
field never starts typing, and Enter saves a field and moves to the next.
Each option keeps it.

## Options

1. Enter is the only way into typing, and the mode is shown where the
   keys go. Enter on a role lands in the chat box without typing (Kira
   answers relay#261). Enter that saves a field keeps typing on the next
   field, since the operator never left typing; only moving onto a field
   does not start it. The box or field that has the keys draws its own
   typing cursor and border, and every hint reads one mode value. This
   removes the class. It costs a change to the reducer's transitions, a
   property test that no key but Enter or `i` enters typing and none but
   Esc, Tab or a send leaves it, and the goldens.
2. Make the mode visible everywhere and leave the transitions as they
   are. This fixes relay#263's second half and relay#246, but a stray
   letter still sends (relay#265) and a typed word still moves (relay#263).
3. Guard each case. Refuse a one-letter message, or ask before sending
   it, and note "press Enter to type" after unbound letters. This is
   cheap but guesses at what a key meant, case by case.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P2b (2026-11-18, product)

Now (P1), option 1. It holds relay#263, a missed experience goal (E7), and relay#265, where stray letters reach a role as messages. One transition, Enter on a role, waits on Kira's answer to relay#261; the rest can be built now.

## Seen again

- 2026-11-19, from phase P2g (kind: decision): on a conversation, Enter with no reference chosen still starts typing even when scrolled up. Decision 10 says Enter on the input types, so a stricter reading would make Enter do nothing off the input. The conservative path was kept.
- 2026-11-18, triage after P2c (architect): relay#290 is this cause. On a
  page, `e` on the title line opens a retitle editor filled with the
  title (`startEdit` in internal/core/board.go, `opOn("retitle")`), and
  `a`, `A` and `E` open editors too (`KeysPage` in
  internal/core/keymap.go). After k moved the cursor to the page's title,
  the "e" in "Second" opened the editor and "cond" went into it, giving
  "Grant applicationscond". P2c's typing rule covers fields and the chat
  but not these board editors, so a single letter still starts typing.

- 2026-11-20 (P4 First run in the app, decision 16): The conversation opens in MOVING mode, not typing. A newcomer who types 'hi there' right after setup loses the first keys: 'h' moves, 'i' starts typing, and only ' there' lands in the prompt. Only the bottom hint 'i type' says otherwise. Kind: stumble.
