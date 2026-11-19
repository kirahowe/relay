Filed from phase P2i Threads (decision 15). Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay-tui.p2i/internal/render/entries.go

In an ended conversation, the operator's own message is wrapped before links are broken. 'https://evil.example/x?d=abc' becomes 'hxxps://evil[.]example/…', which runs past the bubble width, and the '…' overwrites the bubble's right border ('reply  …' with no │). Seen in the 'Retitling Declined' read-only view at 80 columns. Fix: Break links (Defang) before wrapping, then wrap the result.
