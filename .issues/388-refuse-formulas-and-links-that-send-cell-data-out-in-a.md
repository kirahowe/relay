# Refuse formulas and links that send cell data out in a written workbook

## Context

## Acceptance criteria

- [ ] 

## Plan

## Log
From the adversarial review of P5a (a fresh agent standing in for Codex, 2026-11-19), minor:

edit.clj:185-205. `content-problem` checks only the zip magic or that a CSV is UTF-8. A written xlsx, ODS or CSV can hold HYPERLINK/WEBSERVICE formulas, external links, ODS Basic macros or DDE strings that send cell data out when Kira opens or clicks the file. Matters only if the role is already injected. Excel and LibreOffice mostly ask before running these. In scope ("links that carry data out"), low likelihood.

## Triage after P2i (2026-11-19, product)

Placed now: a guarantee (threat model, links that carry data out). Low likelihood, since it needs an injected :edit role, but in scope. Refuse HYPERLINK, WEBSERVICE, external links, macros and DDE in what relay writes.
