# Rule: code clarity

Applies to every production method and type a change adds or rewrites, and to whoever reviews
it: `/audit-implementation`, `/fix-from-audit`, the `review-code` and `fix-code` stages and
their judges.

## The rule

**A reader who has not seen the design can say what a public method does from its text.**

Clarity is judged by five signs. Each sign has evidence a reviewer can show and a cost a
reviewer can name, so a clarity finding can be refuted like any other finding. A remark that
shows none of the five signs is taste, and `review-recommendations.md` drops it.

## The five signs

| # | Sign | Evidence | Cost if it stays | Severity |
|---|------|----------|------------------|----------|
| 1 | **A fact inferred again.** One fact about a value is tested in three or more places: the same comparison with a constant, the same `instanceof`, the same null test with the same meaning. | Every place, as `file:line`. | A new case needs an edit at every place. A missed place is wrong behaviour with a green build. | WARNING |
| 2 | **A group that travels.** The same three or more values pass together through three or more signatures. | Every signature, as `file:line`. | Each new value widens every signature of the chain. The group has no owner to hold a rule about it. | WARNING |
| 3 | **A null that carries a case.** A nullable component or parameter whose `null` means a separate case the reader must branch on. | The declaration and every branch on it. | A reader of the value learns of the case only from a comment. A new reader that skips the test is wrong in silence. | WARNING |
| 4 | **A comment in place of code.** A comment on a method is longer than the method's body, or it tells the history of earlier changes and names more than two of them. | The comment. | The comment goes stale at the next change, and the code cannot be read without it. | SUGGESTION |
| 5 | **A method a reader without context cannot explain.** The test is in the next section. | The reader's answer. | The next implementer changes the method without understanding it. | WARNING when the reader's account of the steps is wrong or a statement stays unexplained. SUGGESTION when the reader only had to guess a name. |

Sign 1 is the code form of "a fact is recorded, never inferred" (`domain-driven-design.md`).
Sign 2 is the signal that the fields-into-parameters clause of `process-invariants.md` was
missed, and the three tests of that file decide whether the group earns a type.

A sign is counted on the code as the change leaves it. The finding belongs to the change that
added an occurrence: the third place, the third signature, or one more place where three
already stood. A sign the change only passes by is not its finding.

The numbers three and three are starting values taken from one example. A review that finds
them too loose or too tight says so with counts, and the rule is revised.

## The reader without context

The reviewer runs this test on every public method the change added or rewrote whose body has
more than ten statements, and on any method the reviewer could not follow at first reading.

1. Start one read-only subagent. Give it the file that holds the method and nothing else: no
   design, no proposal, no task text, no other file. Tell it to open nothing.
2. Ask three questions. What steps does the method take, in order? Which names did you have to
   guess the meaning of? Which statement can you not explain?
3. Compare the answer with the code and with `design.md`. An account that is wrong, or a
   statement the reader could not explain, is a finding of sign 5. The answer is quoted in the
   finding as its evidence.

A reviewer who knows the design cannot run this test alone, because the missing knowledge is
already in the reviewer's head.

## Two destinations for a finding

A finding that shows a sign goes to one of two places. It never goes to both, and it is never
left out.

- **A recommendation**, when the fix fits the change: it edits only code the change added or
  rewrote and needs no new design decision. It follows `review-recommendations.md` and is
  fixed by the fix stage.
- **Refactoring owed**, when the fix is larger than the change: it would reshape a type the
  change did not touch, change a port, or revise a decision of `design.md`. Such a finding is
  not a recommendation. It does not block the verdict, and nobody fixes it in this change.
  It is written down so that it cannot be lost.

An item of refactoring owed has this form in the report:

```
O<N>. **<short title>** (`file:line`)
   Sign: the number and name of the sign.
   Evidence: every location that shows it.
   Cost: what the next change in this area pays while it stays.
   Direction: the shape that removes the sign, in one or two sentences.
   Pickup: the condition under which a change takes it up. A condition, never a time.
```

## The register

Refactoring owed is recorded in `docs/refactoring-register.md`. The file is a record of the
code, so it lives under `docs/` and a change edits it as an ordinary task (`rule-edits.md`,
"Records of the code do not belong in a rule file").

- The fix stage copies every item of the report into the register. No step of a human is
  needed for the record to exist.
- The pull request of the change lists the entries the branch added, under the heading
  `## Refactoring owed`, so the person who merges sees them.
- A change whose files appear in an entry's evidence meets the entry. It either takes the
  entry up as a preparatory task of its own, or says in its proposal's Non-Goals why not and
  restates the pickup condition. The deferral scouts of `/opsx:propose-checked` and
  `/review-artifacts` read the register beside the archived proposals.
- The change that removes the sign deletes the entry in the same change.

## What this rule does not say

- It does not ask to rewrite code a change does not touch. That is what the register is for.
- It gives no licence for taste. A preferred construct, a name the reviewer likes better or a
  different layout shows no sign and is dropped.
- It does not replace the limits on file size and parameter count. A method can meet both
  limits and still show a sign.

## The failure this rule exists for

The review of `GitObjectsTaskRepository.apply` on the task branch of
`model-task-run-aggregate` (2026-12-18). The method had 20 lines and every gate was green. A
reader without the design could not say what it did. Three causes lay outside the method:

- The fact "this event is an outcome, and maybe an abort" was tested in five places: the
  method itself, `LifecycleRange.ofOutcome`, `TaskLifecycleCommitWriter.build`, the helper
  that builds the tree edits, and `LifecycleWrite.landing`.
- The task id, the event and the closing of the range were passed again to every call of
  `TaskLifecycleCommitWriter`, which holds its tools as fields and its job as parameters.
- A `null` state in the decision meant "this is an outcome".

Rewriting the method five ways moved the difficulty between local variables, parameters of
private methods and a new type, and never removed it. The pipeline could not have reported
it: `review-recommendations.md` counted "clearer" as no impact, the judge of `review-code`
removed such items, and the fix stage applies a SUGGESTION only when it is trivially safe.

## How this is checked

- `/audit-implementation` (step 6, "Clarity") looks for the five signs and runs the reader
  without context.
- The judge of `review-code` fails a report that misses a sign of WARNING severity in the
  touched code, and removes a clarity item that shows no sign.
- A check of the `fix-code` stage fails when an item of refactoring owed has no entry in the
  register. Its judge fails a fix that moved a sign instead of removing it.
- A check of the `deliver` stage fails when the branch added entries to the register and the
  pull request has no `## Refactoring owed` section.
