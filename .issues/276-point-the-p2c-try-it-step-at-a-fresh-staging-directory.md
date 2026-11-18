Kind: minor. Lens: dogfood. Came from phase P2c.
File: docs/plans/log/2026-11-18-P2c.md

Step 1 of the implementer's try_it fails as written: `bb staging init /Users/kira/code/projects/.relay-p2c-try` exits 1 with 'is not empty. Pass --force…', because that directory already exists and has a used log (9 events). Kira would then be trying the phase on someone else's half-used data. Fix: Point try_it at a fresh directory, such as /Users/kira/code/projects/.relay-p2c-tryit (the commands in try_it below, which I ran as written).

## Triage after P2c (2026-11-18, product)

Now. Kira tries each slice herself, and step 1 of P2c's try_it fails as written on a used directory. Point it at a fresh staging directory before P2c goes to her.
