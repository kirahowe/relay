# Decide whether first run sets up a push channel

Filed from phase P4 First run in the app (decision 16).

Kind: decision (a question for Kira, not triaged).

Report:
No pushes are set up on first run (`:messages` has no channels), so messages show only in the client. The alternative is relay init's default of a macOS push; the quieter one was taken. Turning a push on belongs to P5.

## Triage after P4 (2026-11-20, product)

Dropped, decided by product: no push channel on first run. Decision 16 offers features later, in the app, when a use case needs them, and the house model asks for fewer interruptions. Turning on a push is P5's settings work.
