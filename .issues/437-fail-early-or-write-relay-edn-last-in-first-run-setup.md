# Fail early or write relay.edn last in first-run setup

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: architecture. File: src/relay/firstrun_run.clj

Report:
finish! writes relay.edn first, then adds the steward, and throws if no roles were added. A failure there (e.g. setup/ texts missing) leaves relay.edn behind with no steward. The next run sees has-relay-edn? and treats the directory as :ready, and re-setup is refused as :has-relay. This breaks the claim that a stopped run leaves nothing pointing at half a setup for the --data and config-named-directory paths (config-last only protects the config file).

Fix: Check the setup/ texts (setup/starter-texts) before writing relay.edn and fail early; or write relay.edn last in the directory, after the steward is added.

## Triage after P4 (2026-11-20, product)

Later (P2). Only a failed setup hits it, but then a newcomer is stuck with a half setup that relay refuses to redo and has to delete by hand. Write relay.edn last. Absorbs #436.
