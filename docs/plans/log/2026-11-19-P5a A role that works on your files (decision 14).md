# P5a: a role that works on your files (decision 14)

relay only, workspace p5a. Threat-model work: a new writing tool, a grant
and a new process in the steward's shell. relay-tui is not touched.

## What landed

- The steward's shell gains a Clojure REPL. The image carries a JDK, the
  Clojure CLI and the data libraries (noj, docjure, odfdom), fetched at
  build time because the container runs with `--network none`. The REPL
  listens on the container's loopback, and roles reach it through
  ClojureMCP's REPL tools only. relay composes every argument, as
  `relay.shell` does, and the results carry the same labels and provenance.
- The `:edit` grant and a write tool beside `relay.files`, which stays
  move-only. The tool takes a file the role made in its scratch directory
  and writes it to a target inside an `:edit` folder. relay's code on the
  host does the write. Before a replace, the old bytes are kept in the
  data directory. Every write is logged with a number, the before and
  after fingerprints, and `relay undo` restores the original. Undo refuses,
  and says why, when the file has changed since the write. The place
  checks are the ones `relay.files` already uses. A public role cannot
  hold `:edit`.
- The split by task is enforced at config load. A role that can read
  outside text (web, mail, a connection or MCP tool with outside results,
  or an untrusted shell mount) is refused `:edit`. Config shape does not
  change the answer.
- `resources/AGENTS.md` says how a role works on a spreadsheet: compute in
  the REPL, change cells through POI/docjure or odfdom so formulas,
  styles and other sheets survive, force recalculation, save to scratch,
  then call the write tool. README and `spec/relay.allium` describe the
  grant, the tool and undo.

## Tests

- Round trips on artificial xlsx and ODS files, each with formulas, styles
  and two sheets. One cell is edited through the documented path, and every
  other cell, formula and style is checked against the original.
- Property tests for the write and undo state machine, and for the split
  check. Tests that need the container image follow the live shell test's
  pattern, so `bb verify` does not depend on the container service.

## Gate

`lockf -k /tmp/relay-verify.lock bb verify` ran in this workspace. Every
step passed except `catalog`. That check compares relay's
`resources/a2ui/relay_catalog.json` with relay-tui's copy in the sibling
checkout. relay's copy on `main` already has the `Button` entries from
relay#106, and relay-tui's copy does not yet. No file in this stream touches
the catalog. The mismatch needs the relay-tui side to sync, so this stream
did not integrate. It stops at committed work for Kira or the orchestrator to
decide.
