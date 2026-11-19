# Check ODS recalculation in a real spreadsheet app

Kind: decision.

## Context

ODS recalculation is by clearing stored formula results, not by computing them. odfdom has no formula engine, so the documented ODS path strips the cached values of formula cells so LibreOffice or Excel computes them on opening. The tests verify the results are cleared and the formulas, styles and other cells unchanged, but I could not open the file in a real spreadsheet app here. The xlsx path does compute: it evaluates with POI and sets the recalculate-on-open flag.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P3). Matters only if Kira's workbook is ODS (asked in the P5a triage log). An agent can check it headless with LibreOffice if it is installed; otherwise Kira's own try of the slice will show it.

## Kira, 2026-11-19

Her workbook is xlsx. ODS stays covered by decision 14, but this issue does not move up.
