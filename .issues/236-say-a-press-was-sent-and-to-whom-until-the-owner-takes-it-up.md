From the P2 experience walk (2026-11-18). Pressing "Add application" gave
no feedback, and a second press said "Refused. steward has not yet taken up
your last press of that button", which reads like relay chrome and does not
say what is pending. Fix: after a press, relay-tui shows on the card that it
was sent to the owner (named by the role's title) and is waiting, until the
memo is taken up. The refusal names the same thing.

## Seen again

- 2026-11-18: 2026-11-18, phase P2b (kind: minor, lens: dogfood, relay-tui.p2b/internal/core/board.go): A button press gives no feedback. After Enter on 'Add application', nothing on screen changed for about 50 s until the steward's wake ran (press at 16:23:33, wake at 16:24:15, entry at 16:24:18). A second Enter during that time was dropped silently (only one memo/sent was logged). The chat under the page showed nothing either. A newcomer will think the press failed. Fix: Draw a pressed/sent state on the button, such as 'sent · waiting for steward', until the card's rev changes or the memo closes. Mark a press refused for being too soon (ArmDelay) in the status line instead of ignoring it. Also from P2b (stumble): pressing the form button gives no feedback for roughly a minute. The form stays filled, with no 'sent' or 'waiting for steward' message. About a minute later the form clears and an unexplained 'The card's boxes changed; select one again.' appears. A newcomer may press it again and add duplicates.

- 2026-11-18: 2026-11-18, phase P2b (stumble): Pressing the form button gives no feedback for roughly a minute. The form stays filled, with no 'sent' or 'waiting for steward' message. About a minute later the form clears and an unexplained 'The card's boxes changed; select one again.' appears. A newcomer may press it again and add duplicates.

## Triage after P2b (2026-11-18, product)

Now (P1), still blocked on relay#268. Under decision 9 the pending state has to come from relay, not be worked out by the client.
- 2026-11-18 (from phase P2c, stumble): The promised 'Sent to Steward' then 'Steward is working on it' text never appeared in the chat box in any capture (polled every 0.5-1s after a press). The chat box is 3 lines tall and kept showing the steward's last reply, so a press gave no visible acknowledgement except the form clearing. Also seen once at the bottom of the page after the Contacts press: 'The card's boxes changed; select one again.' That is jargon from the old card model and means nothing to a newcomer.
