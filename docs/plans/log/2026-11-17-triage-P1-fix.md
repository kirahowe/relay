# 2026-11-17 triage after P1's fix run

This is the second triage of P1, run after the fix run. The architect went
first, and this entry is product's placement. The plan is
docs/plans/app.md. The P1 triage entry from earlier today
(2026-11-17-triage-P1.md) still stands, and this one adds to it. The fix
run left two kinds of findings from the walk. Replies still use relay's
nouns for the Grants page, and relay-tui still treats a role as what is on
screen while a page is open.

## The architect's shared causes

- relay#214. What a role reads about a card is in relay's words, not the
  operator's. `relay.prompt/board` heads its section "# The operator's
  board" and lists every active card by number and kind with no page,
  placed cards included. The `cards` header gives no page either. The
  guidance then asks the model to translate. relay#186 rewrote that
  prose for relay#179, and relay#210 shows the same failure afterwards
  (the Clerk called Grants a "Grant applications board card"). That makes
  two rounds of one class. It holds relay#179 and #210. relay#167 is part
  of the fix. relay#205, #180, #199, #186 and #198 are related.
- relay#215. relay-tui's hub keeps what is open as two fields (`Focus`, a
  role, and `Board.Page`), and the selection as two more over one list
  that wraps. The title bar and the Roles panel read `Focus` as what is
  on screen. It holds relay#206 ("relay  Clerk" over a page) and #182
  (the wrapping cursor lands on an unpredictable row). relay#187, #151
  and #207 are related.

## Guarantees the architect named

All six are already ready at P1 (relay#57 is blocked on relay#152) and
stay there.

- relay#156: E6 and the lookalike clause. A role can title a page
  "Board", or make a second page that looks like the first with a
  zero-width or fullwidth character. Built in relay.p1, not on main.
- relay#148: a button label holding "] [" draws as two buttons. It
  matters more in P2.
- relay#152: shown text is not made safe in one place. It holds relay#57.
- relay#57: card, recall and resolve text reaches roles and clients raw.
  Recall widened it.
- relay#153: rounded large integers (relay#59), log replay drift
  (relay#82), and P5's round-trip needs exact numbers.
- relay#91: an allow from a client without relay/review counts as
  consent. Kira holds these until she confirms.

## Placements

### Now (ready, P1)

- relay#214, option 1. This is the second round of the naming class, so
  more prose will not fix it. A reply that names the wrong place sends a
  newcomer looking for the page E1 promises in the wrong spot. relay#167
  goes in with it.
- relay#215, option 1. Kira sees "relay  Clerk" over every page she
  opens, and the shared cursor made the walk miss Grants. Decision 7
  blocks the phase on papercuts like these. P2's form keys also read
  what is open, so they should start from one value.
- relay#208: the Grants page is what the slice hands Kira, and its
  headers are cut to "ELIGI…" beside an empty main area. That is a
  papercut decision 7 blocks on.
- relay#201: relay#156's guarantee is only checked by example tests, and
  I2 is a property target. It lands with relay#156.
- relay#156, #148, #152, #153, #91, and #57 (blocked on relay#152): they
  break guarantees and stay at P1.

### Later (ready, P2)

- relay#199: raw `[[card:N]]` in the inline view and Ctrl+T, the same
  reading problem as relay#180.
- relay#207: the Pages count leaves out the Board. It can go into
  relay#215's pass if that is convenient.
- relay#209: a duplicate row matters most once P2's form adds entries.
  relay#167 gives the steward what it needs to check first.

### Later (ready, P3)

- relay#200: long titles on old pages lose four columns.
- relay#202: relay sends a page with its card, so Kira does not see an
  empty page today.
- relay#203: the render test covers what Kira sees. The core test is
  hygiene.
- relay#212: only a hand edit hits it, and P4's first run writes
  relay.edn itself.

### Dropped

- relay#204: the plan's goal and E1 answer it, as the P1 triage did for
  relay#174. A keep-track request gets a page without being asked.
- relay#211: once P1 lands, main is the P1 build. Backward compatibility
  is not kept yet (Kira, 2026-10-23), and the refusal loses nothing.
- relay#213: this is about the walk's brief, not relay. If it comes back
  it belongs in factory's experience workflow.

### For Kira (left in the inbox)

- relay#205: may a reply name the card kind ("with a tracker")?
  Recommendation: no. A reply names a placed thing by its sidebar title
  and says what is on it in plain words ("a list of applications by
  stage"). relay#214's option 1 makes that the default, because the role
  copies what its list says. Changing course later costs one guidance
  line and loosening one grader.

## Next

P1 is still unfinished. Dispatch relay#214 (with relay#167) in relay and
relay#215 (with relay#207 if it fits) in relay-tui in parallel, since they
touch different repos. relay#208 can ride with relay#215. relay#201 goes
with relay#156. relay#165's live runs then show whether E1 holds,
including the naming, and relay#191 and #168's full gate come before P1
is marked ready. P2 starts after that. relay#205 does not block any of
this, since the recommended answer is what option 1 does by default.
