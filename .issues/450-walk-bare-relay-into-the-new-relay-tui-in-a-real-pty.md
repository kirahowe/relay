# Walk bare relay into the new relay-tui in a real pty

Filed from phase P4 First run in the app (decision 16).

Kind: deferred.

Report:
A real pty walk of bare `relay` launching the new relay-tui. The launcher picks the sibling `../relay-tui/bin/relay-tui` (the old main-checkout build), which does not know `relay/setup`. After landing both repos and running `make build` in relay-tui, bare `relay` on a fresh `--config-file` with `--setup-stand-ins` is worth one manual look.
