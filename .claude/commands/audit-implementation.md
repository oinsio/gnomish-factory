---
description: Read-only audit of an OpenSpec change's implementation — per-item completeness, code/test quality and security report with recommendations; changes nothing in the project, saves the recommendations and verdict to temporary-docs/
argument-hint: "[change-name] [quick]"
---

# Implementation Audit (read-only)

Audit how completely and how well an OpenSpec change is implemented. Produce a report with a
verdict and a recommendation **for every item** — every task in `tasks.md`, every requirement,
every quality rule. **Strictly read-only** with respect to the project: no edits to code,
specs or OpenSpec artifacts, no `git` state changes, no commits, no checkbox updates. The
command produces two artifacts and nothing else: the report in the reply, and one Markdown
file under `temporary-docs/` holding the report's actionable tail (step 10).

Unlike a checkbox-trusting verification pass, this command
re-verifies each item against the actual code, applies the project's own quality rules
(`.claude/rules/`) including build/test/mutation gates, and reviews code quality, test quality
and security readiness.

## Input

- `$1` — change name under `openspec/changes/` (not `archive/`). If omitted: when exactly one
  active change exists, take it; otherwise list active changes with AskUserQuestion.
- `quick` anywhere in the arguments — skip the Gradle gate (step 4).

## Steps

### 1. Load artifacts

Read from `openspec/changes/<name>/`: `proposal.md`, `design.md` (if present), `tasks.md`,
every file under `specs/`. Collect:

- the task list with checkbox states,
- all requirement IDs (FR/NFR-*/UX per `traceability.md`) from the proposal,
- delta-spec requirements (`### Requirement:`) and scenarios (`#### Scenario:`),
- design decisions (D-numbers / DEC-numbers) from `design.md`.

Also read `git diff main...HEAD --stat` plus `git status --short` to scope what the
implementation actually touched (include uncommitted work).

### 2. Verify every task item

For **each** task in `tasks.md`, checked or not, find concrete evidence in code/tests
(file:line). Do not trust the checkbox in either direction:

- `[x]` with evidence → ✅, cite the evidence.
- `[x]` without evidence, or evidence contradicts the task text → ❌ CRITICAL,
  recommendation: what to implement or how to reconcile.
- `[ ]` but evidence exists → ⚠️, recommendation: mark done (the human does it).
- `[ ]` and not implemented → ❌ CRITICAL, recommendation: concrete next step.

For a change with many sections, fan out one Explore subagent per `##` section of `tasks.md`
(read-only), each returning per-item verdicts with file:line evidence; run them in parallel.

### 3. Verify every requirement and scenario

Per `traceability.md`: for each FR/NFR/UX from the proposal, grep for an implementing entity
(code doc comment or spec referencing the ID). For each delta-spec requirement/scenario, find
the covering test. Report per ID: ✅ implemented+tested (evidence) / ⚠️ implemented, no
traceability link or no test / ❌ not found. Every ⚠️/❌ gets a specific recommendation.

Then the narrowed-scenario check of `spec-mismatch.md`: diff every delta scenario against its
text at the change's last commit (`git diff HEAD -- openspec/changes/<name>/specs`) and against
the main spec; a WHEN clause that grew a condition or a THEN that lost a promise during
implementation, with no `design.md` decision citing a verified premise (`file:line`), is
❌ CRITICAL — the spec was narrowed so the code would pass. A fixture that pre-establishes a
state production never has before driving the consumer (a `locate` the fixture runs so the
register is already present) is the same finding on the test side (`testing.md`, "Fixtures
assemble through production owners").

### 4. Quality gate (skip if `quick`)

Determine affected modules from the diff; run `./gradlew <module>:check` for them (includes
Spotless, Error Prone/NullAway, Spock, JaCoCo, PIT). Report failures verbatim as ❌ with the
failing task/requirement they belong to. A long PIT run is normal — do not abort it; if the
build cannot run at all, mark the gate SKIPPED with the reason, never as passed.

### 5. Project-rule conformance

Check the new/modified files (from the diff) against `.claude/rules/`:

- `process-invariants.md`: file size (target 100–120 lines, hard cap 200), module boundaries
  (no imports from sibling-module internals), English-only docs/comments.
- `crash-consistency.md`: if the diff adds or modifies a transition with two or more durable
  steps, the change's `design.md`/specs must answer every item of that rule's checklist
  (kill windows named, shapes classified, one recovery owner each) and kill-point specs must
  exist. A multi-step transition without these answers is ❌ CRITICAL.
- `manual-sync-pairs.md`: for every diff file that carries a `Kept in sync with` marker or
  appears in the registry (`docs/sync-pair-registry.md`), verify the counterpart changed too — or the report states
  why no mirrored change is needed. A new file reimplementing a rule that already exists in
  another mode/layer is judged by that rule's preference order.
- `rule-edits.md`: when the change's `tasks.md` has an `## Operator follow-up` section, a rule
  file that lags by exactly the edits listed there is no finding; list the section's bullets
  in the report, and report a listed edit whose text no longer matches the code as built.
- `testing.md`: every new `@DoNotMutate` / `excludedClasses` / `excludedTestClasses` entry has
  a written rationale meeting the rule's bar; specs are Spock, one capability per spec file.
- `logging.md` (where present; otherwise apply the same checks directly): new/modified log
  statements use the level the policy prescribes (no WARN for normal/recovered flow, no
  per-loop chatter at INFO+); untrusted text (agent output, subprocess stderr, tracker
  strings) enters log lines only through the sanitizer choke point; new specs that assert
  logging use the shared capture helper and no test writes to the operator's log.
- `design-decisions.md` adherence: implementation matches each D/DEC decision in `design.md`;
  contradictions are ⚠️ with "fix code or revise design.md" recommendations.
- `implementation.md` + the design's single-owner table: for every row, verify each listed
  consumer takes the value from the owner (not a recomputation), grep the "old way" column's
  pattern across `src/main` and confirm every hit is removed or listed as an exemption, confirm
  the port/constructor no longer accepts the raw form, and confirm the named enforcement (type,
  architecture spec, grep gate) and identity spec exist. An unlisted old-way survivor is
  ❌ CRITICAL; a missing table for a decision that says "once"/"only"/"funnel" is ⚠️ against
  `design-decisions.md`.
- `diagrams.md`/docs: if the change altered behavior described in `docs/` or `README.md`,
  check the prose and Mermaid diagrams still match.

### 6. Code quality review

Review every production file the change added or modified (from the diff), as a code reviewer
would — beyond what static analysis already gates:

- **Correctness risks**: unhandled edge cases (null/empty/concurrent/interrupt), swallowed
  exceptions, resource leaks (unclosed processes, streams, executors), race conditions around
  shared state — this project runs virtual threads and subprocesses.
- **Design**: duplication introduced by the change, dead code, leaky abstractions across
  port boundaries, needless mutability, misplaced responsibility (logic in a config/factory
  class), overly clever code where a plain version exists.
- **Error reporting**: failures must name the problem and the fix (the project's fail-fast
  convention); flag messages that would leave an operator guessing.
- **Reinvention check**: for each new private helper method, named constant, and repeated
  string literal in the diff, grep the codebase for an existing equivalent (same name, same
  value, or same responsibility). If one exists, the verdict is "reuse the canonical one or
  justify the local copy in the report" — an unjustified copy is a ⚠️ finding.
- **Mechanical risk classes** (grep the diff for each):
  - new git/subprocess invocations (`runner.run(...)`, `exec`, `ProcessBuilder`) whose exit
    code is not checked before the output is used;
  - new non-`final` non-`volatile` fields on classes reachable from concurrent slot threads,
    and any attach/set-after-construction initialization protocol;
  - new `catch (Throwable)` or `catch (Exception)` — each requires a written justification
    for its breadth, else narrow it to the expected exception type;
  - new catch blocks that swallow and return a degraded/default value with **no log line** —
    a best-effort path must leave a trace;
  - new log calls interpolating an exception (`e.toString()`, `getMessage()`) as a format
    argument instead of passing the throwable as the trailing argument;
  - new log calls interpolating untrusted text (agent/LLM output, `stderr()`, tracker
    strings) without the sanitizer choke point — ANSI/newline/length unbounded;
  - new poll/retry loops logging per iteration with no first-occurrence/roll-up
    suppression;
  - new virtual-thread spawns whose body logs, without MDC capture/apply/clear.
- **Clarity** (`code-clarity.md`): look for the five signs of that rule in the code the change
  added or rewrote, each with the evidence the rule asks for:
  - grep the diff's comparisons with a constant, `instanceof` tests and null tests, and for
    each one grep the tree for the same test of the same fact (sign 1);
  - list the parameter lists of the methods the change added or widened, and grep for the same
    group of three or more in other signatures (sign 2);
  - read every nullable component and parameter the change added and find the branches on it
    (sign 3);
  - read the comment of every method the change added or rewrote (sign 4);
  - run the reader without context, as the rule describes it, on every public method the
    change added or rewrote whose body has more than ten statements (sign 5). Use one Explore
    subagent per method, given the one file and told to open nothing else.

  A finding whose fix fits the change is a recommendation. A finding whose fix is larger than
  the change is an item of the report's **Refactoring owed** section, never a recommendation.
  The rule says which is which. Then read `docs/refactoring-register.md`: an entry whose
  evidence names a file of the diff is met by this change, and a change that neither took it
  up nor re-deferred it in its proposal's Non-Goals is a ⚠️ finding.

Report each finding with file:line, severity, and a concrete fix suggestion — not applied.

### 7. Test quality review

For every new/modified spec, judge whether it would actually catch a regression:

- Assertions test observable behavior, not implementation wiring ("method calls method").
- Failure paths are tested, not only happy paths; error messages are asserted where the
  contract is "name the problem and the fix".
- No shared mutable state between features; no order dependence; temp dirs/processes are
  cleaned up; no real network or wall-clock sleeps in unit specs.
- Data tables used where a scenario matrix exists; spec names describe behavior.
- Coverage exists at the right level per `testing.md` (port contract specs for adapters,
  in-process unit specs feeding the PIT gate, E2E only where declared).

### 8. Security & production readiness

Review the diff with `security-review`-style scrutiny scoped to this change:

- **Secrets & credentials**: no tokens/keys/passwords in code, tests, fixtures or logs; env
  and config values holding credentials never logged or echoed into error messages.
- **Injection & untrusted input**: subprocess arguments built from tracker/task data are
  passed as argv lists (never shell-interpolated); paths from task state are validated
  against traversal; YAML/JSON from the task repo parsed with safe settings.
- **Sandbox boundaries** (NFR-S IDs): container/egress guarantees the change claims are
  actually enforced, not just configured; trust-table/passport checks fail closed.
- **Dependencies**: new/updated dependencies noted, with known-CVE check left to OSV in CI
  but flagged here if a dependency looks unmaintained or overly broad.
- **Operational readiness**: failure modes are observable (logged at the right level, no
  silent catch), retries/timeouts bounded, no unbounded queues or memory growth.

Findings here use the same severity scale; anything exploitable or fail-open is CRITICAL.

### 9. Report

```
## Implementation Audit: <name>

### Summary
| Dimension        | Result                          |
|------------------|---------------------------------|
| Tasks            | X/Y verified done (Z mismatches)|
| Requirements     | A/B traced and tested           |
| Quality gate     | pass / fail / skipped (quick)   |
| Project rules    | N findings                      |
| Code quality     | N findings                      |
| Test quality     | N findings                      |
| Security/prod    | N findings                      |

### Tasks (per item)          — verdict + evidence/recommendation for every task
### Requirements (per ID)     — same, for every FR/NFR/UX and scenario
### Quality gate              — failing checks with output excerpts
### Project rules             — findings with file:line
### Code quality              — findings with file:line and suggested fix
### Test quality              — findings per spec file
### Security & prod readiness — findings, fail-open/exploitable first
### Recommendations, ordered  — CRITICAL first, then WARNING, then SUGGESTION
### Refactoring owed          — items O1, O2, … in the form of code-clarity.md, or "None."
### Verdict                   — ready to archive / not ready (blockers listed)
```

Recommendations follow `.claude/rules/review-recommendations.md`: its item format (Problem,
Impact, Fix, Fix risk), its "Worth fixing" tests and drop list — drop every item that fails
them — and its verdict rule. Here the verdict reads `ready to archive` or `not ready`.
Refactoring owed follows `.claude/rules/code-clarity.md` ("Two destinations for a finding"):
its items take no part in the verdict.

Every finding must carry a `file:line` reference and an actionable recommendation — no vague
"consider reviewing". Severity for an implementation: CRITICAL — wrong or missing behaviour, a
task claimed but not done, a red gate, anything exploitable or fail-open; WARNING — a gap that
will bite later (missing test or traceability, a rule violated); SUGGESTION — polish. End with
a reminder that nothing in the project was modified and the human decides what to apply.

### 10. Persist the actionable tail

After the report is written to the reply, write its **Recommendations, ordered**,
**Refactoring owed** and **Verdict** sections — verbatim, same language as the reply, no translation, no rewording —
to one new file:

```
temporary-docs/audit-<change-name>-<YYYY-MM-DD>.md
```

The file is written in the language the conversation is held in: `temporary-docs/` is the
one place in the repository where documentation may be in the human's language rather than
English — everywhere else (`docs/`, `openspec/`, `.claude/`, code comments) documentation is
English only (`process-invariants.md`, "Documentation language"). When that language is not
English, add its ISO 639-1 code before the extension (`.ru.md`, the convention the directory
already follows); an English report keeps plain `.md`. Start the file with a level-1 heading
naming the change and the date, then the three sections exactly as they appear in the reply. If the file already exists
(a second audit of the same change on the same day), overwrite it — the newer audit
supersedes the older one. Nothing else is written: no other file, no edit to `tasks.md` or
`design.md`. In the reply, name the file's path in one line after the Verdict.

`temporary-docs/` is scratch space: `openspec/**` artifacts must not reference this file
(`process-invariants.md`, "No references to temporary files"); a finding worth keeping goes
into the change's own artifacts by the human, not by a link.
