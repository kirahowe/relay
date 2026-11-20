# Show the no-background line on the done screen after declining

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay.p4/src/relay/firstrun_run.clj

Report:
Answering 'no' to the background question never shows the :declined line. finish! returns :service nil when service? is false, so done-lines always gets nil. The last screen leaves out the 'relay runs only while relay-tui is open, so chats end when you close it' line that decision 16 calls for. Reproduced: the done screen after 'no' shows only 'Your steward is set up...' and 'Press Enter to start.'

Fix: In finish! return :service (if service? (start...) :declined) whenever the service step was asked, and test the 'no' path's lines.

## Triage after P4 (2026-11-20, product)

Later (P2). Someone who answers no is never told chats end when relay-tui closes. Take it with #469 and #449.
