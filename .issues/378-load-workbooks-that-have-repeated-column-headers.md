# Load workbooks that have repeated column headers

Kind: stumble.

## Context

Reading my real workbook (Hear Here financial year 2025-2026.xlsx, run on a copy) failed. The first step printed 'Duplicate colname detected: "Category" is used on columns 3, 6'. The very next step then failed with 'Don't know how to create ISeq from: clojure.lang.Var$Unbound'. Real finance sheets often have repeated headers, so the loader should cope. The second error hides the cause and sends the reader to the wrong place.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log
