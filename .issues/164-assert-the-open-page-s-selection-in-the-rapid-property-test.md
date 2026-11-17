Filed from phase P1.

Kind: minor. Lens: tests. File: /Users/kira/code/projects/relay-tui.p1/internal/core/pages_test.go.

I put the original bug back in a copy: keepBoardSelection checks b.Cards instead of b.shownCards(). Only the deterministic `TestAnOpenPageFollowsItsCardWhenRelayPutsAnotherOnIt` caught it. The rapid property `TestAnOpenPageIsAlwaysListedAndHasTheKeys` passed even though its arrangements now include page-41 holding card 41. The property checks BoardCard(b).ID, and BoardCard falls back to a shown card, so a stale SelID with stale Line/Col/Box goes unnoticed. Fix: In the property, also assert that when the open page is a PagePage, b.SelID is in OpenPage().Cards, and that BoardCard(b).ID == b.SelID.
