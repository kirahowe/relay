# Keep a symlinked relay.edn a symlink when /setup writes it

## Context

settings_run/write-atomically! renames a temp file over relay.edn. When relay.edn is a symlink, the link becomes a plain file and the target is left as it was. Write through to the link's real path instead, keeping the same atomic rename beside the target.

## Acceptance criteria

- [ ] 

## Plan

## Log
