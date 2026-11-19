# Pass ClojureMCP's eval timeout from :timeout-seconds

Kind: minor. Lens: dogfood. File: src/relay/repl.clj.

## Context

The tool description and README say an evaluation may run :timeout-seconds (170 in my config), but ClojureMCP stops it at 20 s with "Eval timed out after 20000ms". The result has is_error false and the evaluation keeps running in the REPL. Each clojure_eval also starts a fresh ClojureMCP JVM, at about 4-5.5 s per call even for (+ 1 1), so a 30-step session spends 2-3 minutes on startup alone. Fix: Pass ClojureMCP's eval timeout from :timeout-seconds, or tell the model the real limit, and mark a timeout as an error. Consider keeping one long-lived MCP server per container instead of one JVM per call.

Came from phase P5a, a role that works on your files (decision 14).

## Acceptance criteria

- [ ] 

## Plan

## Log

## Triage after P5a (2026-11-19, product)

Later (P2). A timeout comes back as success while the evaluation keeps running, and each call spends 4 to 5 s starting a JVM. For a real workbook session that is minutes of waiting and a model that thinks a step worked. Fix the reported limit and the error flag first; a long-lived MCP server can go with relay#385's per-role house.
