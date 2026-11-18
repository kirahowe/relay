# Decide whether an own-save rev bump may skip the button re-arm

## Context

Kind: decision. Came from phase P2d.

Arming a button reached by her own Enter-save: I kept ArmDelay at 0.6 s, because a doubled Enter on the last field is the stray key it guards against. The extra wait in the walk comes from relay's answer to her own save bumping the card's rev, which re-arms the button, because the rev is part of the button's id. I did not remove that re-arm: it touches the arming rule (the relay#98 family). If she wants, an own-save rev bump on an unchanged button could skip the re-arm. That needs her yes.

## Acceptance criteria

- [ ] 

## Plan

## Log
