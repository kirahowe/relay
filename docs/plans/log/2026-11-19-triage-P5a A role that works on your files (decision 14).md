# 2026-11-19 triage after P5a, a role that works on your files (decision 14)

This is triage over the inbox after P5a, the first piece of decision 14:
the REPL in the shell, the `:edit` grant and its write tool, and the
split-by-task check. P5a is committed in workspace p5a and has not
landed. The architect ran first. This entry records product's
placements. The plan is docs/plans/app.md.

The goal Kira gave for this work: her agent helps her organize and manage
her finances, starting with a workbook she already has, and in time owns
the finances and makes whatever artifact fits, a new spreadsheet or a
page in relay.

## The architect's shared causes

- relay#385 (new). relay.shell's house is one container, one REPL, one
  `/scratch` and one set of mounts per data directory, shared by every
  `:shell` role. Decision 14 holds only if no role in the house ever
  reads outside text, so P5a made the whole house the unit of trust:
  the sibling rule, the house-wide untrusted-mount refusal, and
  write-file! refusing every write while shared scratch labels name
  outside text. Symptoms: relay#368, #374, #359 (blocked on it).
  Related: #351, #360, #372, #366, #370. With these rules Kira's setup
  (a steward with `:shell` that reads mail, beside a books role with
  `:edit`) is refused at load. Options: (1) a house per `:edit` role;
  (2) one container with a scratch and mounts per role; (3) keep the
  house-wide rule.
- relay#363 (existing, P5a deferred; the analysis went into its
  details). Memos are the only channel between roles, and a memo is
  free text carrying its sender's labels. The cleanroom-style ask in
  decision 14 is not built, so P5a refuses memos with outside text to an
  `:edit` role, legitimate asks included. Symptoms: relay#375, #369.
  Related: #370. Options: (1) build the ask; (2) hold such memos for
  Kira as ids; (3) keep the refusal.
- relay#386 (new). The spreadsheet helpers live in resources/AGENTS.md
  as Clojure source that the model retypes into `clojure_eval` each
  session. The suite never loads them and they have no contract.
  Symptoms: relay#355, #378, #379, #380. Related: #384, #373, #365.
  Options: (1) a tested `relay.sheets` namespace loaded in the house
  REPL; (2) bb test extracts and runs the AGENTS.md blocks; (3) fix each
  helper.
- relay#387 (new). Writes are a second record (`:edits`) beside
  `:moves`, sharing the log's sequence numbers, and every surface built
  for moves had to be found and patched. Symptoms: relay#357, #352,
  #381. Related: #361, #362, #371. Options: (1) one record of changes
  with a kind; (2) two records behind one dispatch; (3) fix each text.

## Guarantees the architect named

- relay#358: no data loss. set-xattrs! drops attributes it cannot set,
  an unreadable kept `.xattrs` reads as `{}`, and undo still says the
  file is the version from before. Placed now.
- relay#376: the same guarantee for ACLs, at lower reach. Placed now;
  whether ACLs matter is a question for Kira (below).
- relay#369: decision 14's split at the wake. Already blocked on
  relay#363. Check it against P5a's `decide* :memo` refusal when #363 is
  built.
- relay#368 and #374, through relay#385: nothing broken today. Whatever
  #385 builds must keep "no session that can run in an `:edit` role's
  shell can hold outside text", with the adversarial review.
- relay#360: the end-to-end test of the split-by-task backstop is
  missing. Placed now.
- relay#345: already ready at P1. P5a adds that pruning or moving files
  out of `~/Sync/relay` must never prune or strand `edits/`, or undo
  loses the original of Kira's files. Noted in its details.

## Placements

### Now (ready, P1)

- relay#385, option 1: Kira's own setup is refused at load, so P5a
  cannot reach her hands for the finance goal at all. Option 3 rules her
  setup out for good. Option 2 leaves a shared REPL that relay would have
  to argue is a boundary. Option 1 keeps decision 14 as written. Full
  loop and adversarial review. Kira is asked to confirm the cost below.
- relay#358: a guarantee as above. Kira's Finder tags on her finance
  files must not vanish without her being told.
- relay#376: a guarantee as above. Until Kira answers, the fix reports
  a lost ACL in the same report as #358.
- relay#360: a guarantee as above. It goes with #385, which moves the
  backstop and needs this test to show it still holds.
- relay#377: kind experience, E5 missed: giving the books role its
  folder meant editing relay.edn by hand. This is P5's own done line,
  and the plan names the `:edit` folder as P5's first folder connection,
  so P5 takes it.

### Later (ready, P2)

- relay#386, option 1: first after #385. A cell write on a formula does
  nothing, a date becomes text and a SUM range does not grow, all
  silently. Undo recovers the bytes, but a silently wrong total in
  Kira's books is the failure she would mind most.
- relay#387, option 1: confusing write numbers and texts that say move
  for a write, but nothing lost. The merge is cheapest before the folder
  kind (#371) arrives as a third record. Takes #361 and #362 inside it.
- relay#363, option 1: tidying the workbook Kira already has needs no
  outside text, so the ask blocks nothing yet. It is the next need once
  the books role should use statements from mail or the web.
- relay#384: the finance goal itself is untested. #385 comes first so
  Kira can try it at all; #386 and #365 close it. It stays open as the
  acceptance check.
- relay#365: the eval case from Kira's words that shows a role working
  on a workbook on its own. Write it after #386.
- relay#354: a timeout comes back as success while the evaluation keeps
  running, and each call spends 4 to 5 s starting a JVM.
- relay#356: ODS bytes accepted at an .xlsx path leave a workbook Excel
  calls corrupt. Undo recovers it; the check is small.
- relay#361: writes in relay ready and the undo key, inside #387.

### Later (ready, P3)

- relay#350, #351, #353: code tidiness Kira never sees. #351 may go away
  with #385.
- relay#362: a `files_edits` tool, inside #387.
- relay#366: becomes a per-house value under #385 option 1.
- relay#367: a possible test cleanup race. It costs agents a rerun.
- relay#371: decided by product. A write may create its missing folder,
  recorded and removed on undo when empty, as a kind in #387's record. A
  new file in an existing folder covers the first use.
- relay#372: decided by product. No restart command yet. `relay house
  down` gives a fresh REPL, and under #385 option 1 it takes one role.
- relay#373: matters only if Kira's workbook is ODS (asked below).
- relay#383: the try_it script needs a non-interactive mode an agent can
  walk. Kira tries the slice herself, so it blocks nothing.

### Dropped

- relay#364: the plan already has "Direction: a page becomes a
  dashboard", which lets Kira's use of pages pick the widgets. A finance
  page can be built today with pages and forms.
- relay#382: it reports that undo and cleanup worked with no residue.
  Nothing to do.

### Left for Kira

- relay#370 (question 2 below).

## Questions for Kira

1. relay#385: a books role with `:edit` gets a shell container and REPL
   of its own, beside the shared one the steward uses. That is a second
   JVM with noj, about 2G of memory while it runs. Is that fine on your
   Mac? Recommendation: yes. It is the only option that keeps your
   steward's mail and shell next to a books role that edits files.
   Changing course after it is built costs the phase; before, nothing.
2. relay#370: P5a refuses `:edit` to the dead-letter handler, roles that
   may add roles, and the daily-note writer, since each reads other
   roles' free text. Your steward is all of these, so the books role has
   to be a separate role. Keep the list? Recommendation: keep it.
   Narrowing it later is a small change; widening it after a role has
   written files with contaminated sessions cannot be undone in trust.
3. relay#376: must a file's ACLs survive a write and undo, or is it
   enough that relay tells you when they did not? Recommendation: tell
   you, and keep bytes, permissions and extended attributes exact. Your
   Sync folders are unlikely to carry ACLs. Adding full ACL restore
   later is a contained change.
4. Your workbook: is it xlsx, ODS or Numbers? Decision 14 covers xlsx
   and ODS, not Numbers. ODS recalculation (relay#373) is not checked in
   a real app yet. Recommendation: work on xlsx (export from Numbers if
   needed). If it is ODS, #373 moves up.
5. Try P5a before #385? Your real setup is refused at load, but you
   could try it today on the staging playground with a copy of your
   workbook and a steward without `:shell`. Recommendation: yes, once
   P5a lands, so your use shapes #386 before it is built. Skipping it
   costs nothing but that early feedback.

## Next

Land P5a (it is committed in workspace p5a), then dispatch relay#385
option 1 with #360 under the full loop and the adversarial review, once
Kira answers question 1. #358 and #376 can run beside it as one small
change in relay.edit. Then #386, with #384 and #365 as its proof that
the agent works on a workbook from Kira's words.
