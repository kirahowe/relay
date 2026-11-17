export const meta = {
  name: 'experience',
  description: 'Walk the whole user journey so far as a newcomer and judge it against the plan\'s experience goals',
  whenToUse: 'After a user-facing phase lands (the phase loop calls it with userFacing), or when the coordinator wants a product read of the whole journey. args: {root?, plan?, phase?, tryIt?, config?}.',
  phases: [
    { title: 'Setup', detail: 'read factory.edn' },
    { title: 'Walk', detail: 'use the product as the user would; a verdict on each experience goal' },
  ],
}

// Product's review (docs/process.md, rule 10). The dogfood lens asks whether one phase is
// broken when used for real. This asks whether the whole journey meets the experience the
// plan is aiming for. The reviewer has not read the code, so it sees what the user sees.

const ROOT = args.root || 'the current working directory'

const CONFIG_SCHEMA = {
  type: 'object',
  properties: { plan: { type: 'string' }, dogfood: { type: 'string' } },
  required: ['plan', 'dogfood'],
}

phase('Setup')
const cfg = args.config || await agent(`Read factory.edn at the root of ${ROOT} (an EDN map) and return these fields as plain strings, using the default when a key is absent or nil: plan (:plan, default "doc/plans/current.md"), dogfood (:dogfood, default ""). If factory.edn does not exist, return the defaults. Do not modify anything.`,
  { label: 'config', phase: 'Setup', schema: CONFIG_SCHEMA, model: 'haiku' })
if (!cfg) return { error: 'could not read factory.edn' }
const PLAN = args.plan || cfg.plan
const HOW = [args.tryIt, cfg.dogfood].filter(Boolean).join('\n')
if (!HOW) return { error: 'no way to use the product: pass tryIt, or set :dogfood in factory.edn', goals: [] }

const SCHEMA = {
  type: 'object',
  properties: {
    goals: { type: 'array', items: { type: 'object', properties: {
      goal: { type: 'string' },
      verdict: { type: 'string', enum: ['met', 'missed', 'not yet testable'] },
      evidence: { type: 'string' } }, required: ['goal', 'verdict', 'evidence'] } },
    stumbles: { type: 'array', items: { type: 'string' } },
    summary: { type: 'string' },
  },
  required: ['goals', 'stumbles', 'summary'],
}

phase('Walk')
const walk = await agent(`You are judging a product as its user would meet it, for the first time${args.phase ? `, now that phase ${args.phase} has landed` : ''}. You have not seen how it is built, and you must not look: do not open source files, tests or diffs. Read only ${PLAN}'s Goal, First slice and Experience goals sections, and the docs a user would read.

Use the product, on a copy of real data and never the original, this way:
${HOW}
Walk the whole journey the experience goals describe from its start, not only what the latest phase added: where each screen or step agrees with the one before it matters as much as each one alone. Keep what you see as evidence (screenshots, or terminal output for a terminal app).

For each experience goal, return a verdict: met, missed, or not yet testable (the phases that serve it have not landed), with the evidence. A goal is missed when a newcomer could not do what it says, not when it could be nicer. Then list the stumbles: places a first-time user would hesitate, misread or give up, even if no goal names them. Edit nothing; delete the copy of the data and stop anything you started before you return.`,
  { label: `experience${args.phase ? `:${args.phase}` : ''}`, phase: 'Walk', schema: SCHEMA, model: 'sonnet' })
if (!walk) return { error: 'the walk failed', goals: [] }

const missed = walk.goals.filter(g => g.verdict === 'missed')
log(`${walk.goals.length - missed.length} of ${walk.goals.length} experience goals met or not yet testable; ${walk.stumbles.length} stumbles`)
return { ...walk, missed }
