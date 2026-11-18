# Stop the status tick redrawing while a focused button is off screen

Kind: deferred. Came from phase P2e (relay#315).

The status tick keeps redrawing while a focused button is not whole on screen (minor, left as is).

- 2026-11-18 triage after P2e (relay#315), product: dropped. The tick redraws an unchanged frame; nothing Kira sees or waits on is named. Refile if a redraw ever shows as flicker or CPU use.
