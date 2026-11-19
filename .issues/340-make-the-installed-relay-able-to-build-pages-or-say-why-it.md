Filed from phase P2f (2026-11-19). Kind: stumble. From phase P2f.

The installed relay cannot build pages, so the page journey that P2f polishes was unreachable. I could not walk E1/E2/E8 against the matching relay. Either the brew install is behind the checkout or the build needs a deploy first. I cannot tell which.

## Triage (2026-11-19, after P2f)

Placed later (P2). Kira's installed relay is behind the checkout by design (she runs brew upgrade; agents never do), so this is not a product defect. The real gap is that the experience walk ran against the installed relay. Point the walk's try-it at the checkout's relay (the staging playground) so it can judge E1, E2 and E8 on the code under review.
