---
description: Read-only review of an OpenSpec change's artifacts — freshness against the current codebase, completeness, and internal + external consistency; changes nothing in the project, saves the recommendations and verdict to temporary-docs/
argument-hint: "[change-name]"
---

# Artifacts Review (read-only)

Review the **artifacts** of an OpenSpec change — `proposal.md`, `design.md`, delta specs,
`tasks.md` — for three properties:

1. **Freshness** — every assumption the change makes about the project (existing files,
   classes, modules, specs, behavior) is still true in the current codebase.
2. **Completeness** — all required artifacts and sections exist and every requirement is
   carried through the artifact layers (proposal → specs → tasks).
3. **Consistency** — the artifacts do not contradict each other, the stable specs, the
   already-implemented functionality, other active changes, or the project rules.

Differs from `/audit-implementation`: that judges the *implementation* against the
change; this command judges the *change itself* — typically before or during implementation.
**Strictly read-only** with respect to the project: no edits to code, specs or OpenSpec
artifacts, no git state changes. The command produces two artifacts and nothing else: the
report in the reply, and one Markdown file under `temporary-docs/` holding the report's
actionable tail (step 7).

## Input

- `$1` — change name under `openspec/changes/` (not `archive/`). If omitted: when exactly one
  active change exists, take it; otherwise list active changes with AskUserQuestion.
- `$2` — optional: a decision id (`D8`). Scopes the review to that decision: the decision's own
  text, its rows in the single-owner and sync-surface tables, the delta-spec requirements and the
  tasks that cite it. Steps 2–5 run only over those; the coverage matrix is omitted. This is the
  form `design-decisions.md` ("A decision added during implementation") requires before the
  task implementing a decision added mid-apply starts — the rest of the design was reviewed
  already, and re-reading it costs more than it finds.

## Steps

### 1. Load context

- All files of `openspec/changes/<name>/`: `proposal.md`, `design.md` (if present),
  `tasks.md`, everything under `specs/`.
- Stable specs under `openspec/specs/` that the delta specs touch (same capability names).
- Names of other active changes under `openspec/changes/` and of recently archived ones
  (`openspec/changes/archive/`, last ~3 months) for overlap checks.
- The relevant rules: `proposal-format.md`, `delta-specs.md`, `design-decisions.md`,
  `traceability.md`, `process-invariants.md`.

For a large change, fan out read-only Explore subagents per dimension (freshness /
completeness / consistency) and merge their findings; run them in parallel.

### 2. Freshness against the current project

A change is written once and implemented weeks later; in between other changes land and
rename what it names, implement part of what it proposes, or decide the opposite. Start from
what landed since the change was last revised:

```
git log -1 --format='%h %cs' -- openspec/changes/<name>/
git log --format='%h %cs %s' <that-commit>..HEAD -- openspec/changes/archive/ <paths the change names>
```

For each change archived after that commit, read its proposal's opening sections and its
delta-spec headings; where it touches the same capability, classes, modules, config keys or
requirement headings, read what it actually did — design and code — before judging. When
`origin/main` is ahead of the checkout (`git log HEAD..origin/main`), check what landed there
too, reading files with `git show origin/main:<path>`, and say in each finding which of the
two the gap is against. Report the overlaps found in a **Landed since** section.

Run `openspec validate <name> --strict`. An `ERROR` is a stale or malformed delta; an
`INFO` line "Archive would refuse this delta … MODIFIED failed for header … not found" means
the stable spec no longer holds the requirement the delta modifies — either it moved since,
or another active change adds it (then that is a sequencing fact, not staleness). Each one
is a freshness finding until explained.

Then run `scripts/check-merged-specs.sh <name>`: it archives the change in a scratch copy and
validates every merged main spec strictly there, the archive stage's verdict before the archive
(`openspec validate <name> --strict` leaves MODIFIED blocks unmeasured). The repository is not
touched. A non-zero exit is a freshness finding quoting OpenSpec's own lines; a failing spec the
change does not touch is reported as a pre-existing failure, not as a defect of the change.

Then, for every concrete claim the artifacts make about the existing project, verify it against
reality (grep/read; cite file:line):

- Files, classes, methods, modules, Gradle projects, config keys mentioned as *existing* —
  do they exist under those names and locations now?
- Descriptions of current behavior ("today the engine does X") — does the code still do X?
- Wiring claims ("`X.build` opens Y and passes it to Z", "Z gains a parameter") — read the
  current signature of the constructor, method or port the claim changes and quote it in the
  finding. A claim modelled on a neighbouring class (the design says "as `W` does") is checked
  against the class it changes, not against `W`: a value the constructor can already derive
  from a parameter it holds is not a new parameter, and a decision that says it is, is stale.
- `MODIFIED`/`REMOVED` requirements in delta specs — does the referenced requirement exist
  verbatim in `openspec/specs/` (delta-specs rule: MODIFIED must restate the current text)?
- Is any part of the change **already implemented** — by an archived change, by another
  merged branch, or directly in code? Partially-implemented scope must be flagged.
- References to other changes (`Supersedes:`, "after <change> lands") — do those changes
  exist and are they in the expected state (active vs archived)?

Each stale claim → ❌ or ⚠️ with what reality looks like now and how to update the artifact.

### 3. Completeness

- **proposal.md** satisfies `proposal-format.md`: all required sections; requirement IDs
  follow `traceability.md` formats; each FR/NFR/UX is verifiable as written; goals/non-goals
  present; open questions (Q-IDs) either answered in `design.md` or explicitly left open; a
  non-goal that defers a known gap names the condition that must pick it up, not a time
  (⚠️ otherwise).
- **Delta specs** satisfy `delta-specs.md`: ADDED/MODIFIED/REMOVED structure; every
  requirement has at least one `#### Scenario:`; scenarios are concrete enough to test.
- **design.md** (when the change alters architecture, ports, or cross-module contracts):
  exists per `design-decisions.md`, decisions have IDs and "Context: driven by FR-X" links.
- **Sync surfaces** (`design-decisions.md`, mandatory category): the design answers
  "shared abstraction or declared pair", or states the explicit
  `Sync surfaces: none` line. Verify the answer against reality: grep
  `Kept in sync with` markers and the registry (`docs/sync-pair-registry.md`) for pairs the change
  touches, and search for an existing same-rule implementation in another mode/layer that
  the artifacts fail to mention. A missing answer, or a "none" contradicted by an existing
  counterpart, is ❌ CRITICAL.
- **Rule edits** (`rule-edits.md`): grep `tasks.md` for a checkbox task that edits a path the
  rule names (`.claude/`, `.gnomish/`, the stable specs, the archive). Each one is ❌ CRITICAL —
  the `implement` stage cannot finish it; the fix is the rule's form (a design decision
  carrying the text, a bullet under `## Operator follow-up`). A follow-up bullet whose decision
  does not carry the text is ⚠️.
- **Single-owner mechanisms** (`design-decisions.md`, mandatory category): every decision
  worded as "once", "only", "funnel", or "the one place" has a table row naming owner, value
  type, consumers by file, the old way removed (or each exemption), and the enforcement; or
  the design states `Single-owner mechanisms: none`. Verify against reality: grep the
  codebase for the old-way pattern and for call sites the consumer column omits. A row whose
  value type is a primitive a consumer could obtain elsewhere, or whose consumers say "all
  paths" instead of naming them, is ⚠️; a missing table for such a decision is ❌. A row that
  names a construction site ("`X.build` opens it") where the invariant belongs ("opened over
  its own clone, so no other can be named") is ⚠️ (`design-decisions.md`, "The row names the
  owner and its invariant, never the construction site"): the fix is to state the invariant
  and name what enforces it, and to leave the site to the code.
- **tasks.md**: every FR/NFR/UX maps to at least one task; every task traces back to a
  requirement or decision; verification steps are automated (specs, gates), not manual.
- **Coverage matrix**: for each requirement ID report proposal → delta spec → task presence;
  a gap in any column is a finding.

### 4. Internal consistency

- No two artifacts assert conflicting things (proposal says A, design decides not-A, a task
  implements a third variant); scenario text matches its requirement's SHALL statement.
- Requirement IDs are unique within the change; every ID referenced anywhere (design, tasks,
  scenarios) is defined in `proposal.md`; no orphan or dangling IDs.
- Terminology is stable: one name per concept across all artifacts (flag drift like
  "stage manifest" vs "stage descriptor" for the same thing; check the "reference, never
  golden" convention).
- `tasks.md` ordering is implementable: no task depends on an artifact produced by a later
  task; checkbox state (if any) is not contradicted by the change's own narrative.

### 5. External consistency

- Delta specs vs stable specs: an ADDED requirement must not duplicate or contradict an
  existing requirement in `openspec/specs/`; MODIFIED/REMOVED must target real ones.
- Vs implemented functionality: proposed behavior must not silently break invariants the
  code already enforces (search for the touched entities in code and tests); when the change
  intends to break one, that must be stated explicitly as MODIFIED/REMOVED, never implied.
- Vs other active changes, MODIFIED-requirement overlap: for every `### Requirement:` under a
  `## MODIFIED` header in this change's deltas, grep the other active deltas for the same
  heading. Each hit without a fixed order in both proposals and a `Layered on ... (sequenced
  before this change)` preamble on the later delta is a WARNING (`delta-specs.md`): the second
  sync silently replaces the first
- Vs other active changes: overlapping files/specs/capabilities → flag the collision and the
  needed ordering.
- Vs deferrals of archived proposals (`proposal-format.md`, the deferral bullet): list the
  files, classes and capabilities the change touches (from `design.md` and `tasks.md`), find the
  archived proposals that name them
  (`grep -rl --include=proposal.md -e '<File>' openspec/changes/archive/`), and read each one's
  Non-Goals for a deferral of a known gap — a unification, a second medium, a window left open.
  For every deferral whose pickup condition this change meets, the change either takes it up (a
  task, a decision) or re-defers it explicitly in its own Non-Goals with the condition restated.
  A met deferral the change does neither is ❌ CRITICAL: the next consumer meets the gap
  unprepared, as task 3.3 of `fix-terminal-receipt-convergence` met NG1 of
  `fix-envelope-medium`. An archived deferral the change's files touch that names a time ("a
  later change") instead of a condition is ⚠️: judge whether this change meets it and say so.
  Report each in the **Deferrals** section, with the archived proposal and its NG-ID. An
  entry of `docs/refactoring-register.md` whose evidence names a file the change touches is
  judged the same way and reported there with its heading (`code-clarity.md`, "The
  register"): neither taken up nor re-deferred is ⚠️.
- Vs removed scenarios (`delta-specs.md`, the REMOVED-requirement rule): for every REMOVED
  requirement, list its scenarios from `openspec/specs/` and check the Reason against that rule.
  Report each in **External consistency** with the scenario title and its fate, or "none".
- Vs deleted mechanisms (`design-decisions.md`, "A decision that deletes a class lists its
  duties"): for every type a decision or a task deletes, grep its callers and implementations
  and check the decision against that section. Report each in **External consistency**.
- Vs narrowed scenarios (`spec-mismatch.md`): for every MODIFIED requirement, diff each
  scenario against its main-spec text (and, for a delta revised in place, against the delta's
  last committed text: `git diff HEAD -- openspec/changes/<name>/specs`). A WHEN clause that
  grew a condition, or a THEN that lost a promise, is ❌ CRITICAL unless `design.md` records the
  decision that narrowed it with the premise verified in code (`file:line`) — a promise removed
  to make the code pass is the patch that rule exists to prevent. Report each in **External
  consistency** with the scenario title and the decision, or "none".
- Vs project rules and ADRs: tech choices match ADR 0001 and `.claude/rules/`; scope fits
  the 1–4 week rule (`process-invariants.md`), else recommend a split; naming is
  kebab-case-descriptive; artifacts reference only durable `docs/` files, never scratch
  locations.

### 6. Report

```
## Artifacts Review: <name>

### Summary
| Dimension            | Result                           |
|----------------------|----------------------------------|
| Freshness            | N stale claims / OK              |
| Completeness         | X/Y requirements fully covered   |
| Internal consistency | N contradictions                 |
| External consistency | N conflicts (specs/code/changes) |

### Landed since         — each change/commit landed after the change was last revised: overlap or "none"
### Freshness            — each stale claim: artifact:line, current reality, suggested edit
### Coverage matrix      — requirement ID → proposal / delta spec / task (✅/❌ per column)
### Completeness         — missing sections/scenarios/tasks with the rule they violate
### Internal consistency — each contradiction with both citations
### External consistency — conflicts with stable specs, code, active changes, rules
### Deferrals            — each archived deferral the change's files meet: taken up / re-deferred / missing, or "none"
### Recommendations, ordered — CRITICAL first, then WARNING, then SUGGESTION
### Verdict              — ready to implement / needs revision (blockers listed)
```

Recommendations follow `.claude/rules/review-recommendations.md`: its item format (Problem,
Impact, Fix, Fix risk), its "Worth fixing" tests and drop list — drop every item that fails
them — and its verdict rule. Here the verdict reads `ready to implement` or `needs revision`.

Severity for artifacts: CRITICAL — implementing as written would build the wrong thing,
re-implement what already landed, or break existing behavior undeclared; WARNING — gap or
drift that will surface during implementation; SUGGESTION — clarity/traceability polish. End
with a reminder that nothing in the project was modified and the human decides what to apply.

### 7. Persist the actionable tail

After the report is written to the reply, write its **Recommendations, ordered** and
**Verdict** sections — verbatim, same language as the reply, no translation, no rewording —
to one new file:

```
temporary-docs/review-<change-name>-<YYYY-MM-DD>.md
```

The file is written in the language the conversation is held in: `temporary-docs/` is the
one place in the repository where documentation may be in the human's language rather than
English (`process-invariants.md`, "Documentation language"). When that language is not
English, add its ISO 639-1 code before the extension (`.ru.md`, the convention the directory
already follows); an English report keeps plain `.md`. Start the file with a level-1 heading
naming the change and the date, then the two sections exactly as they appear in the reply.
If the file already exists (a second review of the same change on the same day), overwrite
it — the newer review supersedes the older one. Nothing else is written: no edit to the
change's own artifacts. In the reply, name the file's path in one line after the Verdict.

`openspec/**` artifacts must not reference this file (`process-invariants.md`, "No references
to temporary files"); a recommendation the human accepts is applied to the artifacts
directly (`/opsx:update`), never cited by link.
