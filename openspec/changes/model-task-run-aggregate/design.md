# Design: model-task-run-aggregate

## Context

See `proposal.md`, "Why". The facts below were read in the code on 2026-12-17 and 2026-12-18.

- `TaskState` (`domain/.../engine/TaskState.java`) holds the position, the attempt counter, the
  round list, the totals and the consult counter. `advanceTo(Position)` accepts any position.
- A pass commit records the next position and keeps the passed stage's rounds in the list.
  `startOfStage()` then decides that those rounds belong to a closed visit because the last one
  is `PASSED`. It is called once, from `Engine.resumedFrom`.
- The next position is chosen twice: `StageAttemptLoop` records `Advancement.positionAfter`, and
  `Engine.runStages` calls `Advancement.nextStage` again for its loop.
- `resetAttempts()` has six callers in two modules, each deciding when a visit restarts.
- `BranchShapeClassifier.resumable` reads `Answered` as "no rounds recorded and a decision
  exists". `TrackerAdvisoryNote.repostIfOwed` repeats the inference.
- Attempt exhaustion is compared in `EnginePreflight` and in `StageAttemptLoop`.
- The first stage is spelled `stages().getFirst()` in eight production files.
- `RecordedOutcome` lives in `application/.../app/port/git/`; twenty production files import it.
- `state.json` is read behind a strict version gate, ignores unknown fields, and already carries
  two fields that are omitted when empty (`pendingPolls`, `consultsUsed`).

The glossary already uses "visit of a stage" inside the entries Attempt and Pickup, and the
requirement "Outcome protocol in task.json" names the commits that begin a visit: the decision
commit, the approval commit and the resumed commit, beside the start and the advancement. This
design keeps that meaning and gives it a record.

## Domain model

Required by `.claude/rules/domain-driven-design.md`. Terms are defined in D10.

| Pattern        | Here                                                                                  |
|----------------|---------------------------------------------------------------------------------------|
| Aggregate      | The **task run**: position, current visit, counters, round list, decisions, recorded outcome. `TaskState` is the root for progress; the context and the outcome change with it in one commit (NG2 leaves them as separate values). |
| Entity         | **Stage visit**, identified by its visit number. **Round**, identified by its round token. |
| Value object   | Position, visit opening, attempt record, decision, recorded outcome, escalation report. |
| Domain service | `Advancement`: which position follows a stage, and where a task starts.                |
| Domain event   | The existing `EngineEvent` set. This change adds none.                                 |
| Repository     | `TaskRepository` and `AttemptPersistence`: two files, one commit per transition.       |

### State table of the task run

The table states today's behaviour. Each row is one transition method (D6).

| # | From            | Event                                   | Condition                    | Action                                              | To              |
|---|-----------------|-----------------------------------------|------------------------------|-----------------------------------------------------|-----------------|
| 1 | (none)          | task started                            | start position chosen (D5)   | open visit 1, opening `started`                     | at stage        |
| 2 | at stage S      | round passed                            | `auto`, S not last           | record round; open a visit, opening `advanced`      | at next stage   |
| 3 | at stage S      | round passed                            | `auto`, S last               | record round                                        | pipeline end    |
| 4 | at stage S      | round passed                            | `manual`                     | record round                                        | awaiting approval of S |
| 5 | at stage S      | round failed verification               | attempts left                | record round, burn an attempt                       | at stage S      |
| 6 | at stage S      | round failed verification               | attempts exhausted           | record round, escalate                              | parked at S     |
| 7 | at stage S      | round stopped, arbiter decided          | consult cap not spent        | record round and decision; open a visit, `decided`  | at stage S      |
| 8 | at stage S      | round stopped otherwise                 | none                            | record round, escalate                              | parked at S     |
| 9 | parked at S     | human replied                           | a decision is admissible     | record decision, clear outcome; open a visit, `decided` | at stage S  |
| 10 | parked at S    | returned with no reply                  | the escalation allows it     | clear outcome; open a visit, `resumed`              | at stage S      |
| 11 | awaiting approval of S | approval                         | the tip is at that gate      | clear outcome; open a visit, `approved`             | at next stage or pipeline end |
| 12 | at stage S     | executor could not run, budget spent    | none                            | record round when one ran, escalate                 | parked at S     |
| 13 | at stage S     | run aborted                             | none                            | record the aborted outcome                          | aborted at S    |
| 14 | aborted at S (or a legacy pause recorded past its stage) | returned with no reply | none | clear outcome; the state is kept as recorded, no visit opened | at stage S |

Checks of the rule: every state but "(none)" has a row entering it; every state but "pipeline end"
has a row leaving it. Rows 13 and 14 describe the `take` route only: a manual `run --resume`
refuses an aborted tip (`GitResumeRunner`). Pairs with no row: an approval away from a gate is
**forbidden** (refused, nothing written, as today); a human reply at the pipeline end is
**forbidden** (today `ResumeDecisionGuard`); a human reply while aborted is **not an event of that
state**: only an escalation park is routed to the decision dialog, an aborted tip continues on the
return alone (`TakeLoadedBranchRoutes`); a round event while parked or aborted is **impossible**,
since no round runs while an outcome is recorded: the commit that clears it comes first.

## Decisions

**D1. A stage visit is a number and an opening.** `TaskState` gains the current visit: a number,
counted from 1 for the task and raised by one at each visit-opening transition (rows 1, 2, 7, 9,
10, 11), and the opening, one of `started`, `advanced`, `approved`, `decided`, `resumed`. The
transition that opens the visit sets both, so they land in the commit that already carries the
position (crash-consistency item 4). *Rationale:* the number is an identity the engine mints and
no later step repeats (item 13). *Alternative rejected:* a visit begins only when the position
changes. It contradicts the glossary's Attempt entry and the outcome protocol, which both restart
a visit on an answer.

**D2. Each round record names its visit.** `TaskState` stamps a round with the current visit number
when it records the round. The pass commit (row 2) records the round under the closed visit and
opens the next one, so "the rounds of the current visit" are the rounds whose number equals the
state's. `startOfStage()` becomes that filter and loses its `PASSED` test. *Alternative rejected:*
rely on the `stage` field rounds already carry. Two visits of one stage are then indistinguishable.

**D3. The wire form is additive, with no version bump.** `state.json` gains `visit` (`number`,
`openedBy`) and each entry of `attempts[]` gains `visit`. Both are omitted by a writer that has
none and ignored by the previous release, which reads unknown fields away. A file with no `visit`
is a **legacy record**: the state mapper reads it with number 0 and the opening `unrecorded`, and
applies the old `PASSED` rule once, there, to stamp the closed visit's rounds. *Rationale:* NFR-R2.
*Alternative rejected:* state file version 2. `StateFileVersionGate` refuses every version but its
own, so a previous-release instance could not read a branch this release wrote.

**D4. Two readers read the opening.** `BranchTipFacts` carries the opening in place of the bare
"decisions recorded" flag for the resumable arm: rounds recorded gives `InProgress`; none and the
opening `decided` gives `Answered`; otherwise `Created`. For a legacy record the facts reader maps
"no rounds and a decision exists" to `decided`, in one place. `TrackerAdvisoryNote` asks one
query on the state, "a decision opened this visit and no round ran". `AnsweredTipRedrive.settle`
keeps its guard (no outcome, a decision recorded): it gates the acknowledge re-drive, which is
owed whatever opened the visit, and tests no round.
*Alternative rejected:* keep the inference and add the signal case to it in the next change. That
is a third reader of a rule nobody wrote down.

**D5. `Advancement` is the one chooser of a position.** It gains the start position: the first
stage, or the stage a manual run names. `Engine.runStages` drops its own `nextStage` call and
continues from the position the pass recorded, resolving the stage by name. *Alternative
rejected:* a `firstStage()` accessor on `PipelineDefinition`. The definition would then answer one
of two questions about position and `Advancement` the other.

**D6. The state changes through transitions named after the table's events.** `advanceTo` and
`resetAttempts` are removed. The pass transition takes the stage and the definition and asks
`Advancement` itself, so no caller hands it a position. The decision, resume and approval
transitions replace the six `resetAttempts` call sites and the body of `approveGate`.
*Alternative rejected:* keep `advanceTo` package-private. The escape hatch stays one keyword away
(`implementation.md`, item 3).

**D7. One rule of attempt exhaustion.** A query on the state, taking the resolved limit, is the
only comparison. `EnginePreflight` and `StageAttemptLoop` both call it, so the recovery path and
the live path share one function (crash-consistency item 14). The consult cap is another budget
and keeps its owner. *Alternative rejected:* delete the entry check. A task returned with its
limit already spent would then run one more round.

**D8. The recorded outcome moves to `domain.engine`.** `RecordedOutcome` leaves
`app.port.git` unchanged in shape. `EscalationKind` gains the one rule "this kind asks a human for
a decision", and the three places that decide it today call it. Each of the three is characterised
by a spec first; if they disagree, the disagreement is reported under `spec-mismatch.md` and never
averaged away. *Alternative rejected:* merge it with `TaskOutcome`. One carries the final state and
context and the other is their persisted projection; merging is NG2's subject.

**D9. Alternative zero.** Delete the mechanism and name what is left. Without a recorded visit,
what is left is the inference, which costs nothing per run and is wrong for any state reached by
a route the inference did not foresee. The record costs two small fields per state write. Without
the named transitions what is left is `advanceTo`, which costs a review of every caller on every
change. Nothing here is generated per run that could be prepared once.

**D10. Glossary text.** `docs/glossary.md` gains or corrects, in its "Pipeline" context:
- **Position**: where a task stands in its pipeline: at a stage, awaiting approval of a stage, or
  at the pipeline end. *Not:* a round number or a visit number.
- **Stage visit**: one run of a stage's attempt counter from zero, from the commit that opens it
  to the next such commit. Identified by its visit number. *Not:* a pickup; *not:* a round.
- **Visit opening**: which of five events began a visit: started, advanced, approved, decided,
  resumed.
- **Task run**: everything a task's branch records about its progress: position, current visit,
  counters, rounds, decisions and recorded outcome. They change together, one commit per
  transition.
- **Checkpoint**: a stage with `manual` advancement. Its stop is a **gate**.
- **Round** (corrected): one execution of a stage's executor and its verification, inside one
  stage visit, identified by its round token. *Legacy:* `AttemptRecord`, `AttemptKey.attempt`,
  the `attempts` field of `state.json`.
- **Attempt** (corrected): one round counted against the stage's attempt limit. *Not:* a round
  that burned no attempt.

**D11. Sync surfaces.**
- `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`: both write rounds through the one
  state mapper, and the visit is stamped in `:domain` before either sees the state. No mirrored
  edit; the registry row is unchanged.
- `GitTaskRepository` ↔ `GitObjectsTaskRepository`: both receive the state a transition computed.
  The only edit at both ends is the import of the moved outcome type.
- `TakeFreshClaim` ↔ `TakeContainerFreshClaim`: both spell the first stage. Both move to the owner
  of D5 in one task; the mirrored edit is in scope.
- The position tokens (`atStage`, `awaitingApproval`, `pipelineEnd`) are written by hand in the
  state mapper and in the status mapper, with no declaration. This change touches the first, so it
  declares the pair: a row in `docs/sync-pair-registry.md`, and a round-trip spec for the status
  side beside the existing `StatePositionWireSpec`. *Alternative rejected:* one shared token
  owner. The status document is a published contract (`status-report` v1) whose words must not
  move when the state file's do; the registry already holds the stop and verdict words for the
  same reason.
- The new `openedBy` tokens have one writer and one reader, both in the state mapper. No pair.

**D12. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `Advancement`, next position | `Position` | the pipeline definition | `TaskState` pass and approval transitions; `Engine.java` reads the recorded position | `Advancement.nextStage` call in `Engine.java`; `TaskState.advanceTo` | `TaskState` has no method taking a `Position`; `PositionOwnerBoundarySpec` bans `new Position.` outside `Advancement`, `TaskState` and the state mapper |
| `Advancement`, start position | `Position` | the pipeline definition | `ContainerTerminalDrive`, `TaskTierLaw`, `HostResumeMechanics`, `ContainerResumeRunner`, `AdHocTaskSynthesizer`, `TakeContainerFreshClaim`, `TakeFreshClaim`, `TrackerTaskSynthesizer`, `ContainerTipReader` | `stages().getFirst()` in those files; `TaskState.atStageStart(String)` | the same spec bans `stages().getFirst()` outside `Advancement` |
| `TaskState`, current visit | visit number and opening (a value type) | none | the state mapper; `BranchTipFactsReader`; `TrackerAdvisoryNote`; `Engine.resumedFrom` | the `PASSED` test in `startOfStage`; the "no rounds and a decision" tests in the two readers | `VisitRecordBoundarySpec` scans for the old tests; exemptions: the state mapper's legacy read and the facts reader's legacy arm, each removed by the change that raises the state file version |
| `TaskState`, visit-opening transitions | `TaskState` | none | `DecisionTransition`; `TakeDecisionResume` (four sites); `EscalationResume`; `CheckpointApproval` | `resetAttempts()`; the body of `approveGate` | the methods no longer exist |
| `TaskState`, attempt exhaustion | `boolean` from a query; the limit stays an `int` the stage resolves | none | `EnginePreflight`; `StageAttemptLoop` | the two comparisons of `attemptsUsed` with the limit | `VisitRecordBoundarySpec` bans a comparison of `attemptsUsed()` outside `TaskState` |
| `EscalationKind`, asks a human | `boolean` from a query on the enum | none | `TakeOutcomeMapper`; `TakeLoadedBranchRoutes`; `EscalationResume` | the three local switches | exhaustive switch inside the enum; `EscalationKindOwnerSpec` gains the rule |

Identity spec for the first row: `RecordedPositionIdentitySpec` runs a two-stage pipeline on a real
bare origin and asserts that the stage the engine ran second is the stage the pass commit named.

**D13. Deferrals of archived proposals.**
- `make-checkpoint-gate-durable` NG2, "giving recorded rounds a stage identity": taken up. D2
  gives each round its visit.
- `make-checkpoint-gate-durable` NG5, no round sequence number: kept (proposal NG6).
- `make-checkpoint-gate-durable` NG6, the trace path: re-deferred (proposal NG5).
- `harden-verification-integrity` NG11, no new branch shape while the records stay on the task
  branch: kept. This change adds none.
- `fix-untruthful-operator-reports` NG11, the stop and verdict words: not met; no constant added.

**D14. The record of the decision.** `docs/adr/0024-stage-transitions-by-signal.md` records that
pipelines stop being forward-only, the evidence for it and the two-change order. It is written
here because this change is the first to cite it; `add-signal-transitions` extends it.

## Risks / Trade-offs

- A legacy record is read by two rules that survive in two named places → both are listed as
  exemptions in D12 with the change that removes them, and each has a spec on a recorded fixture.
- The `Answered` correction changes one classification → both shapes take the same resume route;
  `ResumableShapeSpec` asserts the route is unchanged for the corrected state.
- Twenty files change an import → compile-only edits, done in one task, verified by compilation.
- Groups 7 and 8 may overrun → the cut line in `proposal.md`, "Impact".

## Migration Plan

No step for the operator. A new instance writes the visit; an old instance ignores it and keeps
inferring. A task moved from a new instance to an old one and back loses the visit record for the
rounds the old one wrote; the legacy read covers them.

**Requirement map.** D1, D2: FR1, FR2. D3: FR4, NFR-R2. D4: FR3. D5: FR5, FR8. D6: FR6. D7: FR7. D8: FR9. D10: FR10. D11 to D14 serve every requirement.
