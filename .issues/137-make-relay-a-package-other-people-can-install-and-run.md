# Make relay a package other people can install and run

## Context

Kira, 2026-11-15, after the push of relay#93's first parts: "I'd like to
think about how to make this a generically useful package for more than
just me, but I think that's probably it's whole own separate epic. for
now isntalled from head is fine."

Today relay installs only from the head of `main` through Kira's tap
(`kirahowe/tap`), with no versions or releases. Issues already filed
that belong here: relay#115 (short-lived grants instead of long-lived
secrets) and relay#116 (the threat model for relay as something other
people install). Versioned releases came up in the same conversation
and were left for this epic.

## Design notes from 2026-11-14

Kira and an agent talked through what relay would look like as
something anyone can use. On 2026-11-26 she decided the work belongs to
a later phase, and these notes record where the conversation got to.
Where a line says Kira agreed or chose, she said so. The rest is the
agent's proposal and is undecided. The outside facts were looked up on
2026-11-14 and will go stale.

### The goal

Kira's starting point: each person stores their own data, with "no
unencrypted data stored anywhere or going over any wires".

That cannot hold literally, because a model has to read text to work on
it. Plaintext exists on the machine that runs the steward and at the
model provider. Disk encryption on a rented VM does not change the
first, since the key is on the VM while it runs. Zero-retention terms
cover what a provider stores, not what it sees.

Kira agreed with this rewording: plaintext exists only on a machine the
user controls and at the model provider they chose.

### Who runs it

Kira agreed that each person should run their own relay, and said she
does not want to host other people's relays. Hosting would make her
custodian of their data. It would also break the threat model in
`AGENTS.md`, which leaves out targeted attackers and anyone with a
shell on the machine. A service that holds many people's data can leave
out neither. relay#116 is the issue for that threat model.

The proposed main path is a signed Mac app on a Mac the person already
owns, because relay's sources are Apple's: EventKit, files, the
keychain. A Mac and iPhone app appealed to Kira. What stood between
relay and that on 2026-11-14:

- Install was a Homebrew tap and `brew services`. A signed app would
  bundle relay, agentloop, relay-tui and webtool and start at login.
  Signing needs an Apple Developer account.
- The setup wizard asked for a shell command that prints the model
  key. Most people have no key. See "Inference".
- Phone access took a tailnet, `tailscale serve` and an ntfy server of
  one's own. See "Connecting the phone".
- relay assumes a machine that stays on. Software cannot fix that, and
  nobody has checked whether relay catches up cleanly after a sleep.

The app plan (`docs/plans/app.md`, P4 and P5) has since taken up first
run and settings.

For someone with no Mac that stays on, the fallback is a one-click
deploy into their own cloud account, on Fly or DigitalOcean rather
than AWS. It loses EventKit, so calendar would need CalDAV, and it
puts their data on a rented VM.

Kira also wants a web experience, to reach more people. That can mean
a browser reaching the person's own Mac, which fits everything here.
It can also mean a product for people with no Mac, and then someone
has to run their relay. The agent recommended the first.

If the Mac serves the web UI, the Mac window and the iPhone app can
start as shells around it, so one A2UI renderer (relay#93) covers
three surfaces.

### Where roles run

The steward stays on the person's machine, where its data already is.
Its shell runs with `--network none` (`src/relay/shell.clj`).

Scouts read hostile text and hold nothing private. By default they
would run in the same local container sandbox, with egress on and
nothing mounted. Fly.io Sprites could be an opt-in runner: one
Firecracker VM each, an egress allowlist set from outside the VM, and
checkpoint and restore. Kira agreed that a sprite per agent inside the
house is redundant, since roles inside are trusted by design.

Kira's first sketch had a tailnet for the agents with one exit node
for scouts. The exit node adds one log and one filter to what a
sprite's own network policy gives, and the agent recommended leaving
it out.

### Connecting the phone

Kira wants this built into the product, with no second sign-up, and
named tsnet. Embedding it works: Tailscale's `libtailscale` has a
Swift wrapper that needs no VPN profile. But the node has to join a
tailnet. If customers never sign up for Tailscale, that tailnet is
Kira's, and she would administer one network holding every customer's
devices, kept apart by her ACLs.

iroh fits the requirement more directly, and Kira liked it. Devices
address each other by public key, so pairing is a QR code on the Mac
that the phone scans. There is no account, no network to administer
and no server that can add a third device. Relays carry only
ciphertext. It reached 1.0 in June 2026 with Swift bindings.

What follows if relay uses iroh:

- iroh connects anyone who knows the Mac's key, so relay has to refuse
  every caller whose key is not on the paired list. Nothing else keeps
  strangers out, so that check needs the adversarial review.
- The lookup server and the relays learn which key is online and
  through which relay. Whoever runs them holds that metadata.
- iOS drops the connection when the app is in the background, so push
  is needed. The same is true of tsnet.
- iroh also runs in a browser as WebAssembly, through relays only. A
  static page that dials the Mac by key would be a web client with no
  TLS pipe to run. Whoever serves that page serves the code that
  handles the key.

Kira's own setup can stay on Tailscale.

Home Assistant's remote access is the other prior art: a pipe that
forwards encrypted bytes while the TLS key stays on the user's box.

### Inference

Kira's picture of a consumer version is that people pay her and she
sets up the inference. There are two ways to build that. She chose the
one where each customer gets a capped key and their Mac talks to the
provider directly. The other, a proxy through her server, would put
every prompt through it in plaintext. OpenRouter mints capped keys per
customer by API. Anthropic's Admin API apparently cannot create keys,
though only third-party pages say so.

Kira asked about open-weight models on rented GPUs such as RunPod, for
a better privacy story. Her own GPUs would make her the proxy again,
and the search turned up no enclave option at RunPod. Who can read
prompts under each setup:

| Setup | Who can read prompts |
|---|---|
| Frontier API with a key per customer | The provider |
| Kira's GPUs on a rented host | Kira and the host |
| An attested enclave host such as Tinfoil | Nobody, if the hardware attestation holds |
| A model on the customer's Mac | Nobody |

Kira agreed that an enclave host is the better choice if rented
compute happens. Only the steward needs it. Scouts hold nothing
private and can stay on a frontier model. A role already names its own
harness and model (`src/relay/dispatch.clj`), so relay's config can
express that split.

### What Kira would still run

In the consumer version she would hold nobody's data and run four
small services: billing and key minting, a push gateway (Apple accepts
pushes only from the app's developer), connection relays, and the web
pipe if there is one. Each should see ciphertext or metadata only.

### Before that phase

Kira called these two good points to carry until then.

Where a config-chosen alternative is cheap, do not build in an
assumption that holds only for her one Mac.

The eval cases can be run against open-weight models without any
product work, because the harness takes a `:base-url`
(`src/relay/harness/agentloop.clj`) and can point at any
OpenAI-compatible host. That would show early whether a private
steward is viable. Nobody has run it. Tool calling may need adjusting
for the host's API, and the baseline cases that pass on Haiku may not
tell models apart.

### Decisions left to Kira

- Whether "anyone" includes people without a Mac. If it does, the
  cloud path becomes the main one, and the Apple-only sources need
  portable equivalents.
- An Apple Developer account for a signed app. It costs $99 a year.
- Whether a sign-in broker such as OpenRouter is acceptable for the
  model key. It is one more party that sees plaintext.
- A paid account with a model host, for the open-weight eval run.

### Not confirmed

- Whether restoring a sprite checkpoint also reverts its network
  policy.
- Whether sprite storage is encrypted at rest.
- Whether Anthropic offers attested enclave inference. Reports
  conflicted.
- Tinfoil's model lineup. A secondary source listed Kimi K3, GPT-OSS
  120B, DeepSeek V4 Flash and Qwen.
- How well iroh's Swift bindings hold up. One project hit a panic in
  them and worked around it.

### Sources

- Sprites: https://fly.io/learn/agent-sandbox/
- `libtailscale` for Swift:
  https://github.com/tailscale/libtailscale/tree/main/swift
- iroh: https://docs.iroh.computer/about/faq and
  https://docs.iroh.computer/languages/wasm-browser
- OpenRouter management keys:
  https://openrouter.ai/docs/guides/overview/auth/management-api-keys
- Tinfoil: https://tinfoil.sh/inference
- RunPod: https://docs.runpod.io/pods/choose-a-pod

## For Kira

What "generically useful" should mean, and in what order, when she
takes this up.

Kira, 2026-11-26 (decision 19 in `docs/plans/app.md`), set the
direction: relay should be like opencode, but for personal agents
rather than coding agents. A person connects the folders, CLIs, MCP
servers and APIs they use, which vary wildly from one person to the
next: sometimes a well-known service such as GitHub, often a one-off
local CLI. relay ships no feature for any one use. The steward builds
pages, scouts and routines from whatever is connected, and the safety
comes from how relay runs each connection, not from what it is.

The uses Kira listed are examples for walks and evals, not features:
keeping track of many projects across repos, finding grants for a
nonprofit and tracking applications, gathering scattered ideas into
buckets or parking them on purpose, long-running research projects with
scouts and synthesis, working through a mail backlog, sorting hundreds
of phone tabs and bookmarks, tracking registered-account contributions
and planning finances, one inbox for GitHub across many public repos, a
coach that notices what she did not ask about, and filing piles of
notes and downloads so they can be found again.

The near-term half runs on Kira's Mac and is in the app plan's P5e:
relay#485 (a local CLI with no network, its writes as a changeset) and
relay#486 (a local MCP server over stdio). What belongs here:

- relay#116, the threat model for other operators, with today's notes
  in its Log.
- relay#115, short-lived and scoped credentials, which a networked CLI
  needs.
- relay#487, runners: where a connection runs, with Fly sprites as an
  opt-in second value.
- relay#488, an allowlisting egress proxy for CLIs that need the
  network.
- relay#489, vetted profiles for well-known services.
- Kira, 2026-11-19: she may later run relay for people, bundling
  inference and search. Until then a self-hosting person brings their
  own keys, so keep those paths.

## Acceptance criteria

- [ ] Kira has said what the epic covers, and its parts are filed.

## Plan

## Log

- 2026-11-26: Kira set the direction (decision 19). Filed relay#485 to
  relay#489. relay#485 and #486 go to the app plan's P5e. #487 to #489
  join relay#115 and #116 here.
