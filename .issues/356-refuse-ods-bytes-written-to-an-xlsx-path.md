# Refuse ODS bytes written to an .xlsx path

Kind: minor. Lens: dogfood. File: src/relay/edit.clj.

## Context

content-problem checks only the zip magic, so ODS bytes written to A.XLSX are accepted (reproduced, write 10). Excel then reports a corrupt file. Fix: For .xlsx require a [Content_Types].xml entry, and for .ods a first 'mimetype' entry of application/vnd.oasis.opendocument.spreadsheet.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P2). A role mistake can leave Kira a workbook Excel calls corrupt. Undo recovers it, so no guarantee breaks, but the check is small and sits in the write path. Can go with relay#386.
