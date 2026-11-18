Kind: minor. Lens: architecture. Came from phase P2c.
File: /Users/kira/code/projects/relay-tui.p2c/internal/core/single_harness_test.go

A 260-line test-only `Single` harness (plus Connected, SingleSurface, and copies in ui, render and wire) keeps single-mode vocabulary alive after #270. It is scaffolding only and is labelled so, but it is a large leftover that invites reintroducing a Single state. Fix: Rename it to something like `convHarness` and consolidate the duplicated harness copies, or file an issue to migrate those tests onto ReduceHub.
