P1 adversarial review (fresh agent standing in for Codex), 2026-11-17. Cosmetic.

render/cardrefs.go:18 escapes markdown specials, but the renderer draws that source raw, so a title holding [ shows a backslash (probe printed ttps\[:\]//evil\[.\]example). Cosmetic, not security. Fix: escape only where the renderer reads markup, or strip the backslashes when drawing.
