# Hang-indent the welcome's starting points as a list

Filed from phase P4 First run in the app (decision 16).

Kind: minor. Lens: dogfood. File: /Users/kira/code/projects/relay.p4/resources/welcome.txt

Report:
The welcome's starting points have no marker, so at 100 columns 'You could start with one of these:' runs into four wrapped lines that read as one paragraph. 'Keep track of something on a page, like job applications or / books to read.' wraps and looks like two items. This hurts E6's plain look.

Fix: Have relay send the starting points as list items (or prefix them with '- ' in welcome.txt) and have the renderer hang-indent the wrapped lines.

## Triage after P4 (2026-11-20, product)

Later (P3). The welcome's copy is a placeholder Kira will refine (decision 16). Do the list layout when she does.
