# Load the spreadsheet helpers as a tested namespace in the REPL, not code in AGENTS.md

## Context

Filed by triage's architect on 2026-11-19, from the inbox after P5a
(decision 14).

The decision at fault is where P5a put the spreadsheet path. The helpers
a role uses to read and change a workbook (`set-xlsx-cell!`,
`set-ods-cell!`, reading a sheet with tablecloth) are Clojure source
inside `resources/AGENTS.md`. The model types them into `clojure_eval`
in each session. They are prose: relay's suite does not load them, they
have no contract for what they return or how they fail, and a `defn`
that fails to compile leaves the next step calling an unbound var. The
P5a round trips test the documented path on fixtures, but not the
helpers the model actually types.

Symptoms:

- relay#355: `set-xlsx-cell!` on a formula cell silently does nothing. A
  date is written as text, and an appended row gets no style and does
  not grow the SUM range. Nothing reports it.
- relay#378: a workbook with a repeated column header fails to load,
  and the next step fails with "Don't know how to create ISeq from:
  clojure.lang.Var$Unbound", which hides the cause.
- relay#379: listing sheets prints `=> nil` and then raw stack-style
  errors with class names.
- relay#380: nothing checks that a re-saved xlsx kept its formulas and
  formatting, and nothing tells the user it may not have.

Related, not blocked: relay#384 (the agent only works through hand-fed
snippets), relay#373 (ODS recalculation unverified in a real app),
relay#365 (no live eval case yet).

## Options

1. A namespace in the house image, such as `relay.sheets`, loaded when
   the REPL starts. It has `read-sheet` (repeated headers made unique),
   `sheets`, `set-cell!` (refuses a formula cell, takes a LocalDate,
   copies the style of the cell above), `append-row!` (extends dependent
   ranges), and `kept?` (compares formulas, styles and other cells with
   the original before the role calls `file_write`). Each returns data
   or throws ex-info with one plain sentence. relay's suite loads the
   same file against the fixtures. AGENTS.md shrinks to when to use
   which function. This removes the class: the code the model runs is
   the code the tests run. Cost: a source file in `resources/house`,
   its tests in bb test (POI and odfdom on the test classpath), and an
   image rebuild.
2. Keep the helpers in AGENTS.md, but have bb test extract each code
   block from AGENTS.md and run it against the fixtures. That catches a
   broken helper, but the model still retypes code, so a typo or a
   partial paste still fails the same way.
3. Fix each helper in AGENTS.md as filed. Each fix is small, and the
   next workbook shape finds the next silent failure.

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P2, first after relay#385), option 1 (a tested relay.sheets namespace in the house image). This is what makes the finance work trustworthy: today a cell write on a formula does nothing, a date becomes text and a SUM range does not grow, all silently. Undo recovers the bytes, so no guarantee breaks, but a silently wrong total in Kira's books is the failure she would care about most. Options 2 and 3 leave the model retyping code.
