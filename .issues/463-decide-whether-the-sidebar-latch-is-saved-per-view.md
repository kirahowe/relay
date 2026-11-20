# Decide whether the sidebar latch is saved per view

Filed from phase P4 First run in the app (decision 16).

Kind: decision (a question for Kira, not triaged).

Report:
The sidebar latch ('stays once it appears') lives in the client for the connection. After a restart relay recomputes it, so a setup whose page was removed returns to the bare screen. A saved 'sidebar seen' view would change that.

## Triage after P4 (2026-11-20, product)

Dropped, decided by product: keep the latch per connection. Decision 16 shows the sidebar when there is something to put in it, and recomputing after a restart does just that.
