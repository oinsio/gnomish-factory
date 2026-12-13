# Rule: a change that needs a rule edited

Applies to every OpenSpec change whose result is not complete until a file under `.claude/` or
`.gnomish/` says something new: a rule gains a section or a checklist item, a list inside a
rule gains an entry, a command gains a step, a stage gains a check.

## The rule

**No checkbox task of a change edits a path the pipeline's stages forbid.** The list of those
paths has one owner, the `forbidden` pattern of the second verify check in
`.gnomish/stages/implement/stage.yaml` (the `fix-code` stage repeats it); it covers the whole
task branch from its merge base, whoever made the commit. The paths are forbidden because they
are what every later round is instructed and judged by: a round that may write them may relax
its own gate.

Such an edit is the operator's. The change still owns its content:

1. **`design.md` carries the edit as a decision**: the file, the place in it, and the text —
   for a row or a sentence the exact wording, for a new section every clause and the failure it
   exists for — complete enough that applying it is a copy, not a judgement. The decision names
   what the branch verifies in the edit's place (a marker, a spec, a grep).
2. **`tasks.md` lists it under `## Operator follow-up`**, as a bullet with no checkbox, naming
   the decision, the commit subject to use and a command that shows the edit landed. A checkbox
   there would stop the `implement` stage, which finishes only when no box is open.
3. **The implementation checks the text against the code as built** (class, spec and field
   names) in the task that builds them, and writes a correction into that bullet. A task report
   is not the place: the `cleanup` stage deletes it.
4. **The operator applies the edit on `main` in a commit of its own, after the change's pull
   request has merged.** Until then the decision in the change is the statement of the rule for
   that change, and an audit of the branch reads it so: a rule file that lags by exactly the
   listed edits is no finding.

## Records of the code do not belong in a rule file

A table or a list that changes whenever the code does — a registry of pairs, a list of
exemptions, an inventory of constants — is a record, not a rule. Kept in a rule file, it turns
every change that touches the code into an operator's step. It lives under `docs/` (or beside
the gate that reads it, as the spec-contract exemptions do under `config/`), the rule cites it
by path, and a change edits it as an ordinary task. `docs/sync-pair-registry.md` is the
precedent. A record still inside a rule file is moved out by the operator when a change next
needs to edit it, instead of becoming one more follow-up.

## The failure this rule exists for

Task 5.6 of `fix-egress-denial-channel` (2026-12-13) asked the `implement` stage to rewrite two
rows of the pair registry and add a third, then inside `.claude/rules/manual-sync-pairs.md`.
The stage implemented twenty-five tasks, reached that one, and escalated: its own verify check
rejects any path under `.claude/`. `harden-verification-integrity` had met the same wall a week
earlier and answered it inside its tasks ("the registry row is NOT edited on this branch"),
with the row's sentence left in a task report that the `cleanup` stage deleted. Neither the
proposal command nor the artifact review knew the constraint, and three more open changes
carried a task of the same shape.

## How this is checked

- `/opsx:propose-checked` writes such an edit in the form above (its rule-edit constraint).
- `/review-artifacts` (step 3, "Rule edits") reports a checkbox task that edits a forbidden
  path as ❌ CRITICAL: the implementation cannot finish it.
- `/audit-implementation` reads the change's `## Operator follow-up` and lists it in its
  report; `/pr-description` repeats it in the pull request's body, where the operator who
  merges sees it.
