From the P2 experience walk (2026-11-18). A press on a form's button sends
the owner a memo, and memos are woken only by `relay tick`, which `relay run`
starts once a minute. Under `relay acp` alone, nothing wakes the memo at all.
The walk pressed Add and waited two minutes with no steward turn. Kira's
relay#98 rule says a press starts a turn "as typing does". Fix: when serve
records a press memo, start that owner's wake straight away (for example by
running the tick early), and say in the try-it instructions for staging that
`relay run` is needed until then.
