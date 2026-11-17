export const meta = {
  name: 'triage',
  description: 'File banked findings as inbox issues; the architect finds shared causes, product ranks the rest by value to the user',
  whenToUse: 'Before the coordinator dispatches the next phase, and at the end of every phase-loop run (which calls it). args: {root?, issuesRoot?, plan?, phase?, incoming?: [{kind, text, lens?, file?}], notConverged?, config?}. incoming items are filed as inbox issues first; kind "experience" is a missed experience goal; notConverged asks whether the blocking findings left are one design problem.',
  phases: [
    { title: 'Setup', detail: 'read factory.edn' },
    { title: 'Bank', detail: 'file each incoming finding as an inbox issue' },
    { title: 'Architect', detail: 'shared causes, and what breaks a guarantee' },
    { title: 'Product', detail: 'rank the rest by value to the user' },
  ],
}

// Two roles, two questions (docs/process.md, rules 8 and 10). The architect asks whether
// issues share a technical cause, and turns a run of symptoms into one structural issue.
// Product asks what matters to the user, and places everything else. Neither edits code,
// changes a locked decision or adds a phase. An issue the architect says breaks a
// guarantee is placed now whatever product thinks of it.

const ROOT = args.root || 'the current working directory'
// Issues are filed in one checkout only. Each jj workspace would give its next issue the
// same number, so parallel streams pass the coordinator's checkout here.
const ISSUES_ROOT = args.issuesRoot || ROOT
const INCOMING = args.incoming || []

const CONFIG_SCHEMA = {
  type: 'object',
  properties: {
    plan: { type: 'string' },
    planLog: { type: 'string' },
    issues: { type: 'string' },
  },
  required: ['plan', 'planLog', 'issues'],
}

phase('Setup')
const cfg = args.config || await agent(`Read factory.edn at the root of ${ROOT} (an EDN map) and return these fields as plain strings, using the default when a key is absent or nil: plan (:plan, default "doc/plans/current.md"), planLog (:plan-log, default "doc/plans/log/"), issues (:issues, default ".issues" if that directory exists at the root, else ""). If factory.edn does not exist, return the defaults. Do not modify anything.`,
  { label: 'config', phase: 'Setup', schema: CONFIG_SCHEMA, model: 'haiku' })
if (!cfg) return { error: 'could not read factory.edn' }
const PLAN = args.plan || cfg.plan
if (!cfg.issues) return { error: `no issue tracker: set :issues in factory.edn. Triage works on issues, so without one it has nothing to work on`, incoming: INCOMING }

const ISSUES = `the \`issues\` CLI with \`--dir ${ISSUES_ROOT}\` on every call (\`issues --help\` lists the commands; \`issues show <id>\` prints an issue with its details)`
const LOG_FILE = `${cfg.planLog}<today's date, YYYY-MM-DD>-triage${args.phase ? `-${args.phase}` : ''}.md`

phase('Bank')
let filed = []
if (INCOMING.length) {
  const bank = await agent(`You file findings as issues. Use ${ISSUES}. Work only in ${ISSUES_ROOT}; edit nothing but issue files.
For each item below, first look for an open issue that already says the same thing (\`issues list\`, then \`issues show\` on likely matches). If one exists, add the new item's text to that issue's details file as a dated line under a "## Seen again" heading and do not file a new one. Otherwise \`issues add "<short imperative title>"\`, which files it in the inbox, then write the item's full text, its kind${args.phase ? `, and that it came from phase ${args.phase}` : ''} into the new issue's details file (\`issues details <id>\` prints its path). An item of kind "experience" is an experience goal of the plan that a review found missed: say so in its details. Do not triage, prioritise, block or link anything: that is the next steps' job. Run \`issues index\` at the end.
Items: ${JSON.stringify(INCOMING)}
Return the ids you filed and the ids you added a line to.`,
    { label: 'bank', phase: 'Bank', model: 'haiku', schema: { type: 'object', properties: {
      filed: { type: 'array', items: { type: 'string' } },
      seenAgain: { type: 'array', items: { type: 'string' } } }, required: ['filed', 'seenAgain'] } })
  if (!bank) return { error: 'could not file the incoming findings', incoming: INCOMING }
  filed = bank.filed
  log(`filed ${bank.filed.length} new issues, ${bank.seenAgain.length} seen again`)
}

const ARCHITECT_SCHEMA = {
  type: 'object',
  properties: {
    causes: { type: 'array', items: { type: 'object', properties: {
      issue: { type: 'string' },
      symptoms: { type: 'array', items: { type: 'string' } },
      decision: { type: 'string' },
      options: { type: 'array', items: { type: 'string' } } }, required: ['issue', 'symptoms', 'decision', 'options'] } },
    guarantees: { type: 'array', items: { type: 'object', properties: {
      issue: { type: 'string' }, guarantee: { type: 'string' } }, required: ['issue', 'guarantee'] } },
    convergence: { type: 'string' },
  },
  required: ['causes', 'guarantees'],
}

phase('Architect')
const architect = await agent(`You are the project's architect. Your one question is technical: do these issues share a cause? You never edit code, never change a locked decision in the plan, never add a phase, and you do not rank issues by how much they matter to the user: the product step after you does that. Use ${ISSUES}.

Read first: ${PLAN} (its locked decisions, constraints and invariants), the newest entries under ${cfg.planLog}, the project's AGENTS.md (in particular any threat model), and the closed issues of the last two weeks (\`issues list --closed\`), so you can see a class that keeps coming back.

Then read every issue in the inbox (\`issues inbox\`) and every open issue that is ready, and do two things:
1. Find causes. When two or more issues, open or recently closed, trace back to one decision or one abstraction, file ONE structural issue (\`issues add\`), with details naming the decision or abstraction at fault, the symptoms, and two or three options with what each costs, the fix that removes the class first. Mark each open symptom blocked on it (\`issues block <symptom> --on <structural>\`) and add the structural issue to its related list. Leave the structural issue in the inbox for the product step to place. Do not invent a cause to have one: most issues have none in common.
2. Name what breaks a guarantee: an issue that breaks one of the plan's invariants, or a guarantee the project's AGENTS.md or threat model says it must keep. Return each with the guarantee it breaks. Do not change its status.
${args.notConverged ? `\nThe phase loop for ${args.phase} did not converge: its fix rounds ran out with blocking findings left (the incoming items of kind "blocking"). Say in convergence whether they are one design problem, and if they are, file it as a structural issue as above. A loop that keeps finding the same kind of defect needs a different design, not another round.\n` : ''}
Run \`issues index\` at the end. Do not commit. Return the causes (the structural issue's id, its symptoms, the decision at fault, the options), the guarantees${args.notConverged ? ', and your verdict on convergence' : ''}.`,
  { label: `architect${args.phase ? `:${args.phase}` : ''}`, phase: 'Architect', schema: ARCHITECT_SCHEMA })
if (!architect) return { error: 'the architect failed', filed }
if (architect.causes.length) log(`${architect.causes.length} causes: ${architect.causes.map(c => c.issue).join(', ')}`)

const PRODUCT_SCHEMA = {
  type: 'object',
  properties: {
    placed: { type: 'array', items: { type: 'object', properties: {
      id: { type: 'string' },
      place: { type: 'string', enum: ['now', 'later', 'drop', 'owner'] },
      reason: { type: 'string' } }, required: ['id', 'place', 'reason'] } },
    questionsForOwner: { type: 'array', items: { type: 'object', properties: {
      issue: { type: 'string' }, question: { type: 'string' }, recommendation: { type: 'string' } },
      required: ['question', 'recommendation'] } },
    next: { type: 'string' },
    logFile: { type: 'string' },
  },
  required: ['placed', 'questionsForOwner', 'next', 'logFile'],
}

phase('Product')
const product = await agent(`You are the project's product lead. Your one question is what matters to the user: what moves the plan's goal and its experience goals, and what can wait or go. You never edit code, never change a locked decision, never add a phase. Use ${ISSUES}.

Read first: ${PLAN}: its goal, first slice, experience goals and non-goals, and its locked decisions. Read the newest entries under ${cfg.planLog}, the user-facing docs, and how the user describes what they want there. Read the code only if an issue cannot be understood without it.

The architect has just looked for shared causes. Its structural issues: ${JSON.stringify(architect.causes)}. Issues it says break a guarantee, which you must place as now whatever you think of them: ${JSON.stringify(architect.guarantees)}.

Place every issue left in the inbox (\`issues inbox\`), the architect's structural issues included. Issues blocked on a structural issue are already placed.
- now: it blocks the first slice, misses an experience goal (an issue of kind "experience" does), or breaks a guarantee as above. Set it ready at P1. This is the exception: most findings are not now.
- later: real, but blocking nothing. Set it ready at P2 or P3 by how much it would matter to the user. This is the default.
- drop: not worth the user's while, or out of scope by the plan's non-goals. \`issues drop\` it, with the reason in its details.
- owner: a question about what the product should do that only the owner can answer. Leave it in the inbox and return it under questionsForOwner with your recommendation and what changing course later would cost.

Record the reasons: write ONE new file ${LOG_FILE} listing the architect's causes and guarantees, every placement with its one-line reason, and every question for the owner. Every issue placed now must appear there with its reason, because nothing joins the plan's work without one. Run \`issues index\` at the end. Do not commit: the coordinator commits the issue files and the log entry.

Return the placements, the questions for the owner, what you would dispatch next and why (a phase of the plan, a structural issue, or nothing until the owner answers), and the log file's path.`,
  { label: `product${args.phase ? `:${args.phase}` : ''}`, phase: 'Product', schema: PRODUCT_SCHEMA })
if (!product) return { error: 'the product step failed', filed, ...architect }

const count = p => product.placed.filter(x => x.place === p).length
log(`now ${count('now')}, later ${count('later')}, drop ${count('drop')}, owner ${count('owner')}`)
return { filed, ...architect, ...product, uncommitted: `issue files and ${product.logFile} in ${ISSUES_ROOT}` }
