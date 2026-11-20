# Decide how first run handles a keychain key that already exists

Filed from phase P4 First run in the app (decision 16).

Kind: decision (a question for Kira, not triaged).

Report:
When the keychain already holds relay-anthropic and the folder has no setup, the conservative path was chosen: stop at a notice. Option B: skip the key question and use the stored key, which needs a design for the empty-steps case (a `--data` folder with no service step would have nothing to ask). Option C: store the new key under a different keychain item name written into the new relay.edn's :api-key-command. Which is wanted?

## Triage after P4 (2026-11-20, product)

Left for Kira, with #465: it touches the keychain on her own Mac and the reinstall journey. Recommendation: option B, use the stored key after a free check, with one line saying a saved key was found.
