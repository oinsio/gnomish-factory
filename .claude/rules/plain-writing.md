# Rule: plain writing

Applies to every text an agent or a human writes for this project: answers in a conversation,
proposals, designs, specs, tasks, documentation, code comments and commit messages, in any
language.

## Why

A reader's attention is the scarcest resource of this project. One person reviews what many
agents write. Every sentence the reader has to decode costs attention that the decision itself
needs. A text that is easy to read gets read, and a text that is hard to read gets skimmed,
and a skimmed specification is approved with its mistakes.

So the writer does the work once, and the reader does not do it every time.

## The rules

1. **Say what happens before you name it.** First explain in words what is going on and why it
   matters. Then give the class, the file or the requirement ID, when the reader needs it.
2. **A code is never the whole name.** Do not call a problem or a decision by a number alone
   ("finding 3", "D16"). Say in a few words what it is about and put the number in brackets.
3. **Write the word, not the mark.** Do not replace a word with a dash, a colon or brackets.
   Write "because", "which is", "so", "that means". A dash that joins two thoughts hides how
   they are related, and the reader has to guess.
4. **One thought, one sentence.** Split a sentence that carries several clauses. A list item is
   a full sentence with a verb.
5. **No invented words.** Do not use a label you made up during the analysis. Use the terms of
   the glossary. The owner of that rule is the section "No jargon; domain terminology is
   welcome" of `process-invariants.md`.
6. **A decision is told as a story.** When the reader must decide, describe the situation as a
   short example, list the options, and say which one you advise and why.
7. **Facts in a table, reasoning in prose.** Use a table for values that are compared row by
   row. Do not put reasoning into table cells.

## What stays as it is

- Headings and labels may be short and need no verb.
- Formats that a tool or another rule prescribes keep their form: the `**Implements**:` line,
  scenario bullets, requirement IDs, the columns of the single-owner table.
- Decision headings are written `**D1. Title.**`.
- Text that existed before this rule is not rewritten for its own sake. A change that edits a
  paragraph brings that paragraph in line.

## The failure this rule exists for

The artifacts of `add-vault-secrets-provider` (2026-12-17) were first written with 73 dashes
that stood in for words, and with requirement texts that packed three behaviours into one
sentence. The operator had to ask what several decisions meant before he could accept them. The
same content, rewritten as short sentences, needed no explanation.

## How this is checked

No build gate can judge whether a text is easy to read, so review owns it. One cheap signal
exists: `grep -c "—"` over the files a change wrote. A count above zero in new text is a reason
to read those lines again.
