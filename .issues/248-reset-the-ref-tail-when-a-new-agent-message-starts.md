Filed from phase P2b (2026-11-18). Kind: minor. Lens: correctness.
File: /Users/kira/code/projects/relay.p2b/src/relay/hub.clj

The ref tail (`:convs role :ref-tail`) is cleared only by a line that is not a session/update. It is not cleared when one agent message ends and the next begins (a new messageId), and thought chunks don't clear it either. If message A ends with an unclosed "[[fact:" and message B starts with "12]]", relay lists [[fact:12]] under B, although B's words never contain it. This is a reading of the code, not a confirmed run, and it needs an unlikely model output.

Fix: Key the tail by the chunk's messageId, or reset it when the messageId changes. Add that case to the property test a-reference-is-listed-however-the-chunks-split-it.
