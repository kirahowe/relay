# Say on first run when the keychain already holds relay's key

From the P4 adversarial review (2026-11-20). In scope as a recoverable
mistake, not a guarantee break.

If `~/.config/relay/config.edn` goes missing (a dropped symlink, say)
while the keychain still holds `relay-anthropic`, bare `relay` reads the
config as absent. It checks the stored key without replacing it,
suggests `~/relay`, writes a new config.edn pointing there and offers
the service. After the next service restart relay runs on an empty
folder. The real data is untouched, and restoring the config recovers
everything, but the screen never says that a stored key may mean a
setup already exists elsewhere.

Fix: the `:stored-key` screen says relay already has a key, so a setup
may exist, and names where config.edn should be.
