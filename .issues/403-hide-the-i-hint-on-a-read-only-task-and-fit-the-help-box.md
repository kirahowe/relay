Filed from phase P2i Threads (decision 15). Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p2i/internal/core/keymap.go

While a task is focused at the box level, the bottom row still offers 'i type', and a stray key shows '! i to type' over the task. The help box at 80x24 is cut off at the top, so its first rows, including the 'n new' row, can't be seen. It was already cut before this phase; the new 'task:' legend line cuts one more row. Fix: Leave out the i hint when the focused thread is read-only, and make the help scroll or fit 24 rows.
