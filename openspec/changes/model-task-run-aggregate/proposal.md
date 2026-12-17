# Proposal: model-task-run-aggregate

## Why

The code that moves a task between stages decides the same things in several places and infers
facts it never recorded. The next position is chosen twice per pass. A new stage visit is inferred
from "the last round passed". The branch shape `Answered` is inferred from "no rounds and some
decision exists". Every component is correct in isolation and every spec is green, so nothing
shows the scatter. `add-signal-transitions` is next and will let a task enter a stage more than
once and jump between stages; built on the present code, each of its rules would be written in
seven places and the `Answered` inference would misfire on the first jump. The audit that found
this is recorded in `docs/adr/0024-stage-transitions-by-signal.md`, written by this change.

This change puts the area in order first, by `.claude/rules/domain-driven-design.md`, and changes
no behaviour an operator sees except one correction named below.

## What Changes

- **ADDED** a recorded **stage visit**: each visit of a stage has a number the engine mints and a
  recorded opening (started, advanced, approved, decided, resumed), written in the commit that
  opens the visit. Each round record names the visit it ran in.
- **MODIFIED** readers that inferred a visit from the shape of the state now read the record: the
  engine's start-of-stage normalisation, the branch-shape classifier's `Answered` arm, and the
  advisory-note re-post.
- **MODIFIED** the run state changes only through transitions named after domain events. The
  method that accepted an arbitrary position is removed.
- **MODIFIED** one owner each for: the next position, the start position, attempt exhaustion, and
  "does this escalation ask a human for a decision".
- **MODIFIED** the recorded outcome type moves from an application port into `:domain`.
- **ADDED** glossary entries: position, stage visit, visit opening, task run, checkpoint; the
  entries for round and attempt are corrected and list the legacy names the code still carries.
- **One observable correction.** A branch whose current visit was opened by a return without a
  reply, on a task that holds an older decision, is classified `Created` and no longer `Answered`.
  Both shapes resume the same way; the advisory note is no longer posted again in that state.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `git/git-task-persistence`: the state file records the stage visit and each round's visit.
- `lifecycle/task-branch-contract`: a resumable shape is judged from the recorded visit opening.
- `pipeline/stage-engine`: one chooser of the next position; one rule of attempt exhaustion.
- `pipeline/decision-arbiter`: the advisory note is re-posted only for a visit a decision opened.

## Goals

- G1: every fact a reader needs about a stage visit is recorded by the writer that opens the
  visit, and no production reader infers it.
- G2: each decision of this area has one owner in `:domain`, named in the single-owner table.
- G3: the run state has no method that accepts an arbitrary position.
- G4: the glossary defines every term the next change needs, with one meaning each.

## Non-Goals

- NG1: transitions by signal, transition rules, counters and load checks. They are
  `add-signal-transitions`, sequenced after this change.
- NG2: one aggregate type that holds the context, the state and the outcome together, with the
  task repository port reworked to store it whole. This change makes the three change through
  named transitions and puts their types in `:domain`. Pickup condition: the change that adds a
  lifecycle write whose state and whose outcome are computed by two different callers.
- NG3: renaming `AttemptRecord`, `AttemptKey` and the `attempts` field, which name rounds. The
  glossary lists them as legacy names. Pickup condition: the change that next changes the wire
  name `attempts` or adds a field to `AttemptKey`.
- NG4: the five parallel vocabularies of escalation kinds and the host and container twins of the
  resume path. Pickup condition for the vocabularies: NG11 of `fix-untruthful-operator-reports`
  stands, the change that adds a constant to one of the two word sets.
- NG5: giving the round trace path a visit or a round identity. NG6 of
  `make-checkpoint-gate-durable` deferred it "if a tip reader ever appears"; no reader of a trace
  at the tip exists after this change either. Pickup condition restated: the change that adds a
  reader of `attempts/<stage>/<round>/trace.jsonl` at the tip.
- NG6: a round sequence number in the state file. NG5 of `make-checkpoint-gate-durable` rejected
  it and this change keeps that: the visit number counts visits, never rounds.

## Users & Scenarios

- U1: an implementer of `add-signal-transitions` adds a transition rule and finds one place that
  chooses the next position and one record that says how a visit began.
- U2: an operator resumes a task parked before the upgrade; the branch has no visit record and
  the task continues as it did.
- U3: a reviewer reads the glossary and tells a round from an attempt and a visit from a pickup.

## Requirements

### Functional

- FR1: the engine SHALL mint a visit number for a task at each commit that opens a stage visit,
  and SHALL record with it which of five openings began the visit.
- FR2: each round record SHALL name the visit it ran in.
- FR3: the start-of-stage normalisation, the `Answered` classification and the advisory-note
  re-post SHALL read the recorded visit and its opening.
- FR4: a state file with no visit record SHALL be read as it was before this change.
- FR5: the next position after a pass SHALL be chosen once, and the run SHALL continue from the
  position the pass commit recorded.
- FR6: the run state SHALL change only through transitions named after the events of the state
  table in `design.md`.
- FR7: attempt exhaustion SHALL be judged by one rule, on entry and after a round.
- FR8: the start position of a task SHALL have one owner.
- FR9: the recorded outcome type SHALL live in `:domain`, and one rule SHALL say whether an
  escalation asks a human for a decision.
- FR10: `docs/glossary.md` SHALL define position, stage visit, visit opening, task run and
  checkpoint, and SHALL list the legacy names of round.

### Non-Functional: Reliability

- NFR-R1: the kill-point matrix SHALL pass unchanged, and a kill between any two existing durable
  steps SHALL classify to the shape it classified to before.
- NFR-R2: a branch written by the previous release SHALL resume on this one, and a branch written
  by this one SHALL be readable by the previous release.

### Non-Functional: Observability

- NFR-O1: `gnomish status`, `gnomish usage` and the tracker reports SHALL print what they printed
  before for the same branch.

### Non-Functional: Performance, Security, Cost

Considered and not applicable: the change adds no I/O, no credential path and no model call.

## Operator Experience Criteria

- UX1: an operator sees no new output, key or status.
- UX2: no operator action is needed at upgrade; tasks in flight continue.

## Success Metrics

- M1: `grep -rn "advanceTo(" --include=*.java */src/main` returns no line.
- M2: `stages().getFirst()` appears in one production file.
- M3: `Advancement.nextStage(` has no caller outside `Advancement`.
- M4: attempt exhaustion is compared in one production method.
- M5: no production file outside the state mapper's legacy read tests "the last round is PASSED"
  or "the round list is empty and a decision exists" to learn how a visit began.
- M6: the root `./gradlew check` is green with no scenario removed from `openspec/specs/`.

## Open Questions

None.

## Impact

- Modules: `:domain` (engine, branch), `:application` (take and resume routes, port package of the
  recorded outcome), `:adapters:git` (state mapper, both task repositories by import only),
  `:bootstrap` (architecture specs), `docs/`.
- No new dependency, no configuration key, no plugin API change.
- Change scope: groups 1 to 6 of `tasks.md` are what `add-signal-transitions` needs. Groups 7 and
  8 (the recorded outcome's move and the escalation rule) are the cut line: if the change
  overruns, they leave as a change of their own and nothing else moves.
