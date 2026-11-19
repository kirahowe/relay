# Count envelope tools that report contamination at run time in the :edit check

## Context

## Acceptance criteria

- [ ] 

## Plan

## Log
From the adversarial review of P5a, minor:

edit.clj:101-105. `outside-tool?` reads only a tool's static `:labels`. An envelope tool such as cleanroom mail is configured as ["private"] and reports contamination at run time, so the config check accepts an :edit role with the mail tool, though the docstring says mail is refused. The write-time backstop still refuses the write, so no guarantee breaks, but "such a role's sessions are never contaminated" is false.
