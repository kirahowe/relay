Filed from phase P2i Threads (decision 15). Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p2i/internal/render/threads.go

At 80 columns a conversation's name is cut to about 15 characters ('Planning a Bir…', 'Memo Length Pr…'), and the full name appears nowhere: the main box title is just 'Steward' for a live conversation. Tasks lose 6 of those characters to 'task: ' ('task: Check hx…'). The selected row gets a second line for the asker only. Fix: Put the conversation's name in the main box title, as a task's is. Or show the full name on the selected row's second line, as the asker is.

## Seen again

- 2026-11-19 (from phase P2i Threads, stumble): The auto-name was 'Greeting Five Words …' and then 'Greeting Five Words E…', which is clumsy and clipped in a 27-column sidebar. The task row's second line is 'asked by you' and the first is clipped as 'task: Picnic list ← y…', so the same fact is shown twice.

## Triage after P2i (2026-11-19, product)

Placed later, high: at 80 columns an auto-name is cut to about 15 characters and the full name shows nowhere, which blunts the naming Kira asked for. Take the title from the thread, so it goes well after #421.
