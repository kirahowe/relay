# Decide how the key check is made: models list or one completion

Filed from phase P4 First run in the app (decision 16).

Kind: decision (a question for Kira, not triaged).

Report:
The key is checked with a models-list request, which costs nothing, not a real completion. A key without permission to list models would be refused although it could chat. A one-token completion would cost a fraction of a cent.

## Triage after P4 (2026-11-20, product)

Dropped, decided by product: keep the models-list check. It costs nothing and proves the key authenticates, which is what the screen needs.
