Filed from phase P2i Threads (decision 15). Kind: minor. Lens: correctness. File: src/relay/week.clj

`role-summary` takes `:role-labels` from `(first rows)`. A role can now appear in the report through naming rows alone, for example when its conversation started before the window and was named inside it. That role gets `:role-labels nil`, so render.clj's `role-line` calls `text/for-operator` with no labels and never defangs the line. The lines hold only the role id and numbers, so nothing is exposed today, but the role's labels are lost. Fix: Have `report` pass the labels in, e.g. `(core/id-labels (:state walked) role)`, and use them when `rows` is empty. Add a test where the role has only a naming row in the window.

## Triage after P2i (2026-11-19, product)

Placed now: the architect named it under labels travel with text. Nothing leaks today, and the fix is small: pass the role's labels into role-summary and test a naming-only role.
