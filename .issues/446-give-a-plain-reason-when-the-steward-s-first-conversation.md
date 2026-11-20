# Give a plain reason when the steward's first conversation cannot start

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p4/internal/ui/connect.go

Report:
When the steward's first conversation cannot start (reproduced with a missing agentloop), the screen says only 'could not open the conversation: The conversation ended.' The log holds the real cause ('Cannot run program .../agentloop'). The crashed zero-turn wake also counts as a thread: on the next open the newcomer gets the sidebar with two 'conversation' rows and never sees the welcome again.

Fix: relay should send a plain reason when the harness cannot start ('relay cannot find agentloop; reinstall with brew'). Leave crashed zero-turn chats out of firstrun/home's thread count.

## Seen again

- 2026-11-20 (P4 First run in the app, decision 16): The 'relay is ready' screen followed by 'could not open the conversation: The conversation ended.' gives no hint of what to do next. A real failure to start the steward would look the same, and the error text is terse for a newcomer. Kind: stumble.

## Triage after P4 (2026-11-20, product)

Later (P2). Only when the harness cannot start, which a brew install should not hit. The second half matters more: a crashed zero-turn wake hides the welcome for good.
