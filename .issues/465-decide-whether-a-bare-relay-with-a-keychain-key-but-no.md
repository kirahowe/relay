# Decide whether a bare relay with a keychain key but no relay.edn is blocked

Filed from phase P4 First run in the app (decision 16).

Kind: decision (a question for Kira, not triaged).

Report:
A bare `relay` on Kira's real Mac, which has the keychain item but a possibly missing relay.edn, is now blocked with a notice rather than re-set-up. Is that acceptable for the 'reinstall' journey?

## Triage after P4 (2026-11-20, product)

Left for Kira, with #464. Recommendation: answer both together; under #464 option B a bare relay with a keychain key and no relay.edn runs first run and skips the key question.
