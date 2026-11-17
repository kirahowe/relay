export const meta = {
  name: 'phase-loop',
  description: 'Implement one plan phase, fast gate, review panel, fix until clean, commit and integrate into the local trunk, then triage what it banked',
  whenToUse: 'Run one phase of the plan doc named in factory.edn end to end. args: {phase, brief, root?, issuesRoot?, plan?, maxRounds?, review?: "light", userFacing?, offSlice?, findingsFile?, config?}. findingsFile resumes from a JSON list of carried-over findings and skips implementation; config skips reading factory.edn; offSlice (a reason) runs a phase that is not on an unfinished first slice; issuesRoot is the checkout triage files issues in.',
  phases: [
    { title: 'Setup', detail: 'read factory.edn and the first slice' },
    { title: 'Implement', detail: 'test-first implementation of the phase' },
    { title: 'Verify', detail: 'tier-1 gate on the working copy' },
    { title: 'Review', detail: 'architecture / correctness / tests (+ dogfood) lenses' },
    { title: 'Fix', detail: 'blocking findings, re-gate, follow-up-only review' },
    { title: 'Commit', detail: 'commit in the workspace, integrate into the trunk' },
    { title: 'Experience', detail: 'product walks the whole journey against the experience goals (user-facing phases)' },
    { title: 'Triage', detail: 'file banked findings; architect finds causes, product ranks' },
  ],
}

const ROOT = args.root || 'the current working directory'
const PHASE = args.phase
const BRIEF = args.brief || ''
const MAX_ROUNDS = args.maxRounds || 3

// ── Config: factory.edn, read once by a cheap agent unless passed in ───────────
const CONFIG_SCHEMA = {
  type: 'object',
  properties: {
    toolchain: { type: 'string' },
    plan: { type: 'string' },
    planLog: { type: 'string' },
    conventions: { type: 'string' },
    trunk: { type: 'string' },
    commit: { type: 'string' },
    gate: { type: 'string' },
    dogfood: { type: 'string' },
    issues: { type: 'string' },
    slice: { type: 'object', properties: {
      defined: { type: 'boolean' },
      phases: { type: 'array', items: { type: 'string' } },
      done: { type: 'boolean' } }, required: ['defined', 'phases', 'done'] },
  },
  required: ['toolchain', 'plan', 'planLog', 'conventions', 'trunk', 'commit', 'gate', 'dogfood', 'issues', 'slice'],
}

phase('Setup')
const cfg = args.config || await agent(`Read factory.edn at the root of ${ROOT} (an EDN map) and return these fields as plain strings, using the default when a key is absent or nil: toolchain (:toolchain, default ""), plan (:plan, default "doc/plans/current.md"), planLog (:plan-log, default "doc/plans/log/"), conventions (:conventions, default "doc/architecture-and-conventions.md"), trunk (:trunk, default "main"), commit (:commit, default "jj commit"), gate (:gate joined with spaces, default "bb gate"), dogfood (:dogfood, default ""), issues (:issues, default ".issues" if that directory exists at the root, else ""). Then read the plan doc (the :plan path) and its "## First slice" section: slice.defined is whether the section exists, slice.phases the phase ids it lists exactly as the plan's phase headings write them (e.g. "P1"), slice.done whether the section says the slice has landed. If factory.edn does not exist, return all the defaults. Do not modify anything.`,
  { label: 'config', phase: 'Setup', schema: CONFIG_SCHEMA, model: 'haiku' })
if (!cfg) return { phase: PHASE, error: 'could not read factory.edn' }
const PLAN = args.plan || cfg.plan
const T = cfg.toolchain

// Rule 6: a working slice in the owner's hands first. Until it lands, a phase that is not
// on it runs only with a stated reason.
if (cfg.slice.defined && !cfg.slice.done && !cfg.slice.phases.includes(PHASE) && !args.offSlice) {
  return { phase: PHASE, error: `phase ${PHASE} is not on the plan's first slice (${cfg.slice.phases.join(', ')}), which has not landed. Run a slice phase, or pass offSlice with the reason.` }
}

const CTX = `Workspace: ${ROOT}, a jj workspace of this repo. Work ONLY inside it: cd into it for every command and never edit files in other workspaces; other streams run in parallel in sibling workspaces.
Read ${PLAN} IN FULL first: goal, locked decisions, constraints, invariants, phase definitions, baseline. Obey AGENTS.md and ${cfg.conventions}.
You are working on phase ${PHASE}. ${BRIEF}
Hard rules: prefix toolchain commands with \`${T}\` in the same shell call; never export environment variables, never use env vars for config, never install software (stop and report instead); never kill processes by pattern (only PIDs you started); never push; do not commit and NEVER run \`bb integrate\` unless your task is the Commit stage (review must happen before anything reaches ${cfg.trunk}, whatever the phase brief says); other sessions may share the checkout; never print secrets.
Locked decisions change only when the user changes them. On a genuine product or design choice do not guess: take the conservative path and report it under decisions_needed with the options.
Long commands can exceed 10 minutes: use run_in_background and wait for the notification.`

const IMPL_SCHEMA = {
  type: 'object',
  properties: {
    summary: { type: 'string' },
    files_changed: { type: 'array', items: { type: 'string' } },
    tests_added: { type: 'array', items: { type: 'string' } },
    decisions_needed: { type: 'array', items: { type: 'string' } },
    deferred: { type: 'array', items: { type: 'string' } },
  },
  required: ['summary', 'files_changed', 'decisions_needed', 'deferred'],
}
const VERIFY_SCHEMA = {
  type: 'object',
  properties: {
    green: { type: 'boolean' },
    summary: { type: 'string' },
    failures: { type: 'array', items: { type: 'object', properties: {
      name: { type: 'string' }, detail: { type: 'string' }, preexisting: { type: 'boolean' } },
      required: ['name', 'detail', 'preexisting'] } },
  },
  required: ['green', 'summary', 'failures'],
}
const FINDINGS_SCHEMA = {
  type: 'object',
  properties: {
    findings: { type: 'array', items: { type: 'object', properties: {
      severity: { type: 'string', enum: ['blocker', 'major', 'minor'] },
      file: { type: 'string' }, issue: { type: 'string' }, fix: { type: 'string' } },
      required: ['severity', 'file', 'issue', 'fix'] } },
    verdict: { type: 'string' },
    try_it: { type: 'string' },
  },
  required: ['findings', 'verdict'],
}
const COMMIT_SCHEMA = {
  type: 'object',
  properties: {
    commits: { type: 'array', items: { type: 'string' } },
    integrated: { type: 'boolean' },
    reason: { type: 'string' },
  },
  required: ['commits', 'integrated', 'reason'],
}

const DIFF = `the phase's uncommitted diff (\`jj --no-pager diff --git\`)`
const LENSES = {
  architecture: `ARCHITECTURE lens. Check ${DIFF} against ${cfg.conventions} and the plan's constraints: layering, where logic lives, file/function size, naming and idiom consistent with surrounding code, no dead code, no scope creep beyond phase ${PHASE}, docs/specs updated where behaviour changed. Blocker only for real architectural damage.`,
  correctness: `ADVERSARIAL CORRECTNESS lens. Assume ${DIFF} is wrong and try to prove it: edge cases, numeric precision and equality, time and date boundaries, sign and unit conventions, concurrency, partial failure, data loss, security. CONFIRM each suspected bug with a throwaway test (in a scratch dir, or a focused test run) before reporting; drop anything you cannot substantiate. Do not edit tracked files.`,
  tests: `TEST ADEQUACY lens. Judge whether the tests added for phase ${PHASE} would catch regressions. Check the plan's invariants relevant to this phase are property-tested with meaningful generators (not trivially satisfied, shrinkable, enough trials). Then MUTATION PROBING in an isolated jj workspace so you never touch the working copy under review: \`jj workspace add --name mutants -r @ <scratch-dir>/mutants\`, apply 6-8 small semantic mutations to the most invariant-critical changed production code (not test helpers or cosmetic code), one at a time, run the relevant tests there, record survivors. Clean up: \`jj abandon mutants@ && jj workspace forget mutants\`, delete the dir. A surviving mutant in invariant-critical code is major (name the missing test); one in incidental code is minor.`,
}
LENSES.combined = `COMBINED lens for a small phase: one pass covering ${LENSES.correctness} Also briefly check architecture/conventions. Skip mutation probing unless the phase touches invariant-critical pure code.`
if (args.userFacing && cfg.dogfood) {
  LENSES.dogfood = `DOGFOOD lens. Use what phase ${PHASE} built the way the user would, on a COPY of real data, never the original: ${cfg.dogfood}. Walk the real flows end to end, including messy inputs the tests do not cover. Report what is broken, confusing or slow, each confirmed by reproducing it. Do not edit tracked files; delete the copy afterwards. Also return try_it: the exact commands the owner runs to try this phase themselves, from a plain shell, on a copy of their data. Run them yourself first, exactly as written, so they work.`
}

const FLOOR = `Severity floor: any confirmed exposure of secrets, credentials or private user data (logs, errors, files, network), data loss or corruption, wrong money or other user-trusted numbers, or a security hole is AT LEAST major, even if the window is small. Never file those as minor.`

const followUp = (lens, prior) => `FOLLOW-UP review (${lens} lens). Do NOT start a fresh audit. (a) For each prior finding below, check whether it is now fixed; report any that is not, at its original severity. ${lens === 'tests' ? 'Re-apply each previously surviving mutant (in an isolated jj workspace as before, then clean up) and confirm it is now killed. ' : ''}(b) Report only NEW blocker/major problems introduced by the fixes themselves (look at what changed for these findings). Prior findings: ${JSON.stringify(prior)}`

const verify = (round) => agent(`${CTX}
Run the tier-1 gate on the current working copy: \`${T}${cfg.gate}\`. Do NOT fix anything. Classify each failure as preexisting (listed in the plan's Baseline or the gate config's :quarantine, or provably untouched by \`jj --no-pager diff --stat\`) or new. green=true only if there are no NEW failures.`,
  { label: `verify:${PHASE}:r${round}`, phase: 'Verify', schema: VERIFY_SCHEMA, model: 'haiku' })

const review = (lenses, round, priorByLens) => parallel(lenses.map(l => () =>
  agent(`${CTX}
You are a reviewer. ${priorByLens ? followUp(l, priorByLens[l] || []) : LENSES[l]}
Phase summary: ${impl.summary}
Report only what you confirmed. Return findings (blocker/major/minor) with concrete fixes, and a one-line verdict. ${FLOOR}`,
    { label: `review:${l}:r${round}`, phase: 'Review', schema: FINDINGS_SCHEMA, ...(l === 'architecture' ? { model: 'sonnet' } : {}) })
    .then(r => r ? { lens: l, ...r } : null))).then(rs => rs.filter(Boolean))

let impl, v, reviews
if (args.findingsFile) {
  impl = { summary: `Resuming phase ${PHASE} from carried-over findings in ${args.findingsFile}. ${BRIEF}`, decisions_needed: [], deferred: [] }
  reviews = [{ lens: 'carryover', findings: [{ severity: 'major', file: args.findingsFile, issue: `Address every finding listed in ${args.findingsFile} (all severities, including minors, unless one is wrong; then explain why).`, fix: 'see file' }] }]
  v = { green: false, summary: 'not yet verified', failures: [] }
} else {
  phase('Implement')
  impl = await agent(`${CTX}
Implement phase ${PHASE} completely, test-first (property tests for pure logic per the plan). Before returning, run the tier-1 gate (\`${T}${cfg.gate}\`) and make it pass. Do NOT commit. Return a summary, changed files, tests added, decisions_needed (genuine product/design choices where you took the conservative path), and anything deferred.`,
    { label: `implement:${PHASE}`, phase: 'Implement', schema: IMPL_SCHEMA, model: 'sonnet' })
  if (!impl) return { phase: PHASE, error: 'implementer failed' }
  v = await verify(0)
  const panel = args.review === 'light' ? ['combined'] : ['architecture', 'correctness', 'tests']
  reviews = await review(LENSES.dogfood ? panel.concat(['dogfood']) : panel, 0, null)
}

const history = []
let round = 0
const blocking = () => reviews.flatMap(r => r.findings.filter(f => f.severity !== 'minor').map(f => ({ lens: r.lens, ...f })))

while (round < MAX_ROUNDS && (!v.green || blocking().length)) {
  round++
  const todo = blocking()
  const newFails = v.failures.filter(f => !f.preexisting)
  history.push({ round, verify: v.summary, blocking: todo.length })
  log(`round ${round}: ${newFails.length} new failures, ${todo.length} blocking findings`)
  const fix = await agent(`${CTX}
Fix round ${round} for phase ${PHASE}. Address every item below test-first; if you believe a finding is wrong, do not change code for it: explain why in your summary. Before returning, run the tier-1 gate (\`${T}${cfg.gate}\`) and make it pass. Do NOT commit.
New gate failures: ${JSON.stringify(newFails)}
Blocking findings: ${JSON.stringify(todo)}`, { label: `fix:${PHASE}:r${round}`, phase: 'Fix', schema: IMPL_SCHEMA, model: 'sonnet' })
  if (fix) { impl.decisions_needed.push(...fix.decisions_needed); impl.deferred.push(...fix.deferred) }
  v = await verify(round)
  // Follow-up review: only the lenses that raised blocking findings, checking those
  // findings and what the fix touched. A fresh audit every round never converges.
  const priorByLens = {}
  todo.forEach(t => { const l = t.lens === 'carryover' ? null : t.lens; if (l) (priorByLens[l] = priorByLens[l] || []).push(t) })
  delete priorByLens.architecture  // low yield on follow-up; the fix agent and correctness cover its majors
  delete priorByLens.dogfood       // the correctness follow-up checks the dogfood fixes
  let lensesToRerun = Object.keys(priorByLens)
  if (!lensesToRerun.length) {
    lensesToRerun = ['correctness']
    priorByLens.correctness = todo.length ? todo : [{ severity: 'major', file: args.findingsFile || '', issue: 'Confirm the carried-over findings were fixed correctly and nothing regressed.', fix: '' }]
  }
  const rerun = await review(lensesToRerun, round, priorByLens)
  // architecture and dogfood are not re-run: their blocking findings went to the fix
  // agent, so only their minors stay (left blocking, they would stall the loop forever)
  const retired = r => ({ ...r, findings: r.findings.filter(f => f.severity === 'minor') })
  reviews = reviews.filter(r => r.lens !== 'carryover' && !lensesToRerun.includes(r.lens))
    .map(r => (r.lens === 'architecture' || r.lens === 'dogfood') ? retired(r) : r)
    .concat(rerun)
}

// Rules 7, 8 and 10: nothing banked is lost and nothing banked blocks. Triage files
// minors, deferred work and open questions as inbox issues; the architect looks for shared
// causes and product ranks the rest by value to the user.
const triage = async (extra, notConverged) => {
  if (!cfg.issues) { log('no :issues in factory.edn: banked findings are returned, not filed or triaged'); return null }
  phase('Triage')
  const incoming = [
    ...minors.map(m => ({ kind: 'minor', lens: m.lens, file: m.file, text: `${m.issue} Fix: ${m.fix}` })),
    ...impl.deferred.map(d => ({ kind: 'deferred', text: d })),
    ...impl.decisions_needed.map(d => ({ kind: 'decision', text: d })),
    ...extra,
  ].filter((item, i, all) => all.findIndex(o => o.kind === item.kind && o.text === item.text) === i)
  try {
    return await workflow('triage', { root: ROOT, issuesRoot: args.issuesRoot || ROOT, plan: PLAN, phase: PHASE, incoming, notConverged,
      config: { plan: PLAN, planLog: cfg.planLog, issues: cfg.issues } })
  } catch (e) {
    log(`triage workflow did not run (${e}): install triage.js beside phase-loop.js`)
    return null
  }
}

// Rule 10: after a user-facing phase lands, product walks the whole journey so far as a
// newcomer would. A missed experience goal goes to triage, which places it now.
const experience = async (tryIt) => {
  phase('Experience')
  try {
    return await workflow('experience', { root: ROOT, plan: PLAN, phase: PHASE, tryIt, config: { plan: PLAN, dogfood: cfg.dogfood } })
  } catch (e) {
    log(`experience workflow did not run (${e}): install experience.js beside phase-loop.js`)
    return null
  }
}

const remaining = blocking()
const minors = reviews.flatMap(r => r.findings.filter(f => f.severity === 'minor').map(f => ({ lens: r.lens, ...f })))
const tryIt = reviews.map(r => r.try_it).filter(Boolean).join('\n')
if (!v.green || remaining.length) {
  const blockingLeft = [
    ...remaining.map(f => ({ kind: 'blocking', lens: f.lens, file: f.file, text: `${f.issue} Fix: ${f.fix}` })),
    ...v.failures.filter(f => !f.preexisting).map(f => ({ kind: 'blocking', text: `gate failure ${f.name}: ${f.detail}` })),
  ]
  const triaged = await triage(blockingLeft, true)
  return { phase: PHASE, committed: false, reason: 'not converged', verify: v, remaining, minors, decisions_needed: impl.decisions_needed, deferred: impl.deferred, history, triage: triaged }
}

phase('Commit')
const commit = await agent(`${CTX}
Phase ${PHASE} is gated green and reviewed. Commit it now in THIS workspace as a few logical commits (one concern each) with \`${cfg.commit}\`, each message a single -m holding a subject line, a blank line and a body that says why (pass explicit paths for partial commits: jj has no staging area). Check \`jj st\` first. Write one new plan-log file, ${cfg.planLog}<YYYY-MM-DD>-${PHASE}.md, recording what phase ${PHASE} did (never append to a shared log section: parallel streams conflict on it), and fold it into the last commit.
Then INTEGRATE: run \`${T}bb integrate\` from this workspace (it takes the repo-wide lock, rebases onto ${cfg.trunk}, runs the tier-1 gate and advances ${cfg.trunk}) and follow its output. If it reports rebase conflicts, resolve them in this workspace (never discard the other side's work; in a log or doc file keep both sides), re-run the gate, and run it again. If ${cfg.trunk} is red, stop: only "Fix main:" commits may land. If running \`bb integrate\` is refused (a permission denial, or anything you would have to work around), do NOT move the bookmark by hand or retry another way: return integrated=false with the exact reason, so the orchestrator integrates. Never push. Return the commits (change id + subject), integrated, and reason.`,
  { label: `commit:${PHASE}`, phase: 'Commit', schema: COMMIT_SCHEMA, model: 'haiku' })

const committed = Boolean(commit && commit.commits.length)
const walked = committed && args.userFacing ? await experience(tryIt) : null
const fromWalk = walked && walked.goals ? [
  ...walked.goals.filter(g => g.verdict === 'missed').map(g => ({ kind: 'experience', text: `Experience goal missed: ${g.goal}. Evidence: ${g.evidence}` })),
  ...(walked.stumbles || []).map(t => ({ kind: 'stumble', text: t })),
] : []
const triaged = await triage(fromWalk, false)
return { phase: PHASE, committed, integrated: Boolean(commit && commit.integrated), commit, verify: v.summary, try_it: tryIt, experience: walked, minors, decisions_needed: impl.decisions_needed, deferred: impl.deferred, history, summary: impl.summary, triage: triaged }
