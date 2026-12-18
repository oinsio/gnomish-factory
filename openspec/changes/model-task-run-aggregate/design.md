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
| Aggregate      | The **task run**, type `TaskRun`: the task context with its decisions, the progress (`TaskState`: position, current visit, counters, round list), the recorded outcome, the last escalation and the mark that a tracker write is owed. It has one entry for lifecycle events, `handle` (D17). The facts of a task's birth (base commit, creation time, base pin) never change and stay in the adapter's document. |
| Entity         | **Stage visit**, identified by its visit number. **Round**, identified by its round token. |
| Value object   | Position, visit opening, attempt record, decision, recorded outcome, escalation report. |
| Domain service | `Advancement`: which position follows a stage, and where a task starts.                |
| Run state      | A query on the task run: `Created`, `InProgress`, `Answered`, `AwaitingApproval`, `Parked`, `Aborted`, `CompletedUncleaned` (D19). The first three are the state "at stage S" of the table below, told apart by the visit record and the rounds. |
| Domain event   | The existing `EngineEvent` set. This change adds none.                                 |
| Repository     | `TaskRepository` for lifecycle events and `AttemptPersistence` for rounds: two files, one commit per transition. A lifecycle write reads the run at the registered commit, asks the run what the event changes and lands the answer over that same commit (D17). |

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
| 9 | parked at S     | returned with a reply                   | the recorded outcome is an escalation | record decision, clear outcome; open a visit, `decided` | at stage S  |
| 10 | parked at S    | returned with no reply                  | the escalation asks no question | clear outcome; open a visit, `resumed`           | at stage S      |
| 11 | awaiting approval of S | approval                         | the tip is at that gate      | clear outcome; open a visit, `approved`             | at next stage or pipeline end |
| 12 | at stage S     | executor could not run, budget spent    | none                            | record round when one ran, escalate                 | parked at S     |
| 13 | at stage S     | run aborted                             | none                            | record the aborted outcome                          | aborted at S    |
| 14 | aborted at S (or a legacy pause recorded past its stage) | returned with no reply | none | clear outcome; the state is kept as recorded, no visit opened | at stage S |
| 15 | parked at S    | returned with no reply                  | the escalation asks a question | none: the question is put again                  | parked at S     |

Checks of the rule: every state but "(none)" has a row entering it; every state but "pipeline end"
has a row leaving it. Rows 13 and 14 describe the `take` route only: a manual `run --resume`
refuses an aborted tip (`GitResumeRunner`). Pairs with no row: an approval away from a gate is
**forbidden** (refused, nothing written, as today); a human reply at the pipeline end is
**forbidden** (today `ResumeDecisionGuard`); a reply while aborted is **forbidden**: the rule of D8
refuses it, `run` reports a usage error and `take` never offers one, since it reads replies only
for a park whose reason is `ESCALATION`; a round event while parked or aborted is **impossible**,
since no round runs while an outcome is recorded: the commit that clears it comes first.

Rows 9, 10, 14 and 15 are one event, the **return** of a task, and D8 gives them one owner. Row 9
holds for every escalation kind. That `take` reads a reply only for three kinds is a rule of the
tracker protocol, the park reason, and stays in `:application` (D8).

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

**D3. The wire form is version 2 (amended 2026-12-18).** `state.json` gains `visit` (`number`,
`openedBy`) and each entry of `attempts[]` gains `visit`. Both are required. `task.json` and
`state.json` carry `"version": 2`, so that a branch names its format by one number. The existing
`StateFileVersionGate` refuses a version 1 file, the classifier answers `UnsupportedVersion`, and
the pickup parks the task once with the diagnosis that names the file and the version. No rule
reads a branch of release 0.1.0. *Rationale:* D15; G6. *Alternative rejected:* the additive form
with a legacy read, which groups 4 and 5 built first. It keeps two old rules alive in two places
for branches nobody has, and each later change of the format would add a third. Group 11 removes
it.

**D4. Two readers read the opening.** `BranchTipFacts` carries the opening in place of the bare
"decisions recorded" flag for the resumable arm: rounds recorded, of any visit, gives
`InProgress`; none and the opening `decided` gives `Answered`; otherwise `Created`. D19 keeps
this rule when the run answers it. `TrackerAdvisoryNote` asks one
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

**D8. The recorded outcome moves to `domain.engine`, and the return of a task is decided there
(amended 2026-12-18).** `RecordedOutcome` leaves `app.port.git` unchanged in shape.

The first form of this decision gave `EscalationKind` one rule, "this kind asks a human for a
decision", for three callers. Task 2.3 characterised the three and they answer two questions
(`EscalationAsksHumanCharacterisationSpec`). `TakeOutcomeMapper.parkReason` and
`TakeLoadedBranchRoutes.isEscalationDecision` say which park reason an escalation gets:
`ESCALATION` for an exhausted limit, a question and an exhausted budget. `EscalationResume.decide`
says whether a return with no reply may continue: every kind but a question. A fourth site,
`TakeDecisionResume.resume`, holds both in one switch. All of them then choose the transition:
the only callers of `TaskState.resumed()` and `TaskState.decided()` outside `:domain` are
`TakeDecisionResume` (four) and `EscalationResume` (two).

So the decision is in three parts.

1. **The return is an event the task run handles (D17).** Two commands name it,
   `ReturnWithReply(Decision)` and `ReturnWithoutReply()`, and the run answers each:

   | Recorded outcome | `ReturnWithReply` | `ReturnWithoutReply` |
   |---|---|---|
   | `Escalated`, a question | applied: row 9 | `StillAsked`: row 15 |
   | `Escalated`, any other kind | applied: row 9 | applied: row 10 |
   | `Aborted` | refused | applied: row 14, the state kept |
   | `Paused` at a position that is no gate | refused | applied: row 14, the state kept |
   | `Paused` at its gate, `Completed`, none | refused | refused |

   `TaskRun.replyRequired(EscalationReport)` is the one test behind `StillAsked`. The park
   comment reads it too (D16).
2. **The park reason keeps its owner, `TakeOutcomeMapper.parkReason(EscalationReport)`.** It stays
   in `:application`: `ParkReason` is a type of `:gnomish-plugin-api`, which depends on `:domain`,
   and the rule is the tracker protocol's ("`take` reads a reply only for this park"), which `run`
   does not share. `isEscalationDecision` and the guard of `TakeDecisionResume.resume` ask it.
3. **Two rules cannot disagree unseen.** `ReturnRuleParkReasonSpec` asserts, over the permitted
   subclasses of `EscalationReport`, that a kind for which `replyRequired` is true parks as
   `ESCALATION`. A kind that needed a reply and parked as `INFRA` would be continued by `take`
   and refused by `run`.

Signatures as they stand on 2026-12-18:
`EscalationResume.decide(TaskOutcome.Escalated escalated, @Nullable String decision)`;
`TakeDecisionResume.resume(TakeOrder order, B branch, TaskState finalState)`;
`TakeDecisionResume.resumeReturned(TakeOrder order, B branch, TaskState finalState)`;
`TakeLoadedBranchRoutes.isEscalationDecision(@Nullable RecordedOutcome outcome, @Nullable EscalationReport lastEscalation)`;
`TakeOutcomeMapper.parkReason(EscalationReport report)`.

Not in this decision: `run` treats a `PipelineMismatch` as an internal error
(`EscalationResume.decide`, `RunnerOutcomeLoop.handleEscalated`). The `manual-run` capability
specifies that, it is a rule of the command, and both tests stay where they are.

*Alternative rejected:* two boolean rules on `EscalationKind`, which the escalation of task 8.1
proposed. The callers would still combine two bits with "is a reply present" and choose the
transition, and one of the eight combinations is a kind that needs a reply and parks as `INFRA`.
*Alternative rejected:* one rule with the park-reason answer for all callers. A bare `run --resume`
of an exhausted limit would then demand a decision, against FR3 and FR4 of `make-run-headless`.
*Alternative rejected:* merge the recorded outcome with `TaskOutcome`. One carries the final state
and context and the other is their persisted projection.

**D9. Alternative zero.** Delete the mechanism and name what is left. Without a recorded visit,
what is left is the inference, which costs nothing per run and is wrong for any state reached by
a route the inference did not foresee. The record costs two small fields per state write. Without
the named transitions what is left is `advanceTo`, which costs a review of every caller on every
change. Nothing here is generated per run that could be prepared once. Without the run's own
answer to a return what is left is the four local tests, two of them `instanceof` chains: a
seventh escalation kind (`add-signal-transitions`, D11) gets a silent "no" from both and is
continued with no reply. Without D17 what is left is the rule of each event written in the git
adapter, twice where the two media did not share a helper.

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
- **Park reason**: why the tracker shows a task as awaiting a human: `ESCALATION` (the task itself
  stopped: a spent limit, a question, a spent budget), `CHECKPOINT` (a gate), `INFRA` (the
  environment or the pipeline needs a fix). It decides whether `take` reads a reply. *Not:*
  whether a reply is required; only a question requires one.
- **Return** (of a parked task): a human moving the task back to ready, or `run --resume`, with a
  reply or with none. *Not:* an approval, which opens a gate.
- **Round** (corrected): one execution of a stage's executor and its verification, inside one
  stage visit, identified by its round token. *Legacy:* `AttemptRecord`, `AttemptKey.attempt`,
  the `attempts` field of `state.json`.
- **Attempt** (corrected): one round counted against the stage's attempt limit. *Not:* a round
  that burned no attempt.

**D11. Sync surfaces.**
- `GitAttemptPersistence` ↔ `EnvironmentAttemptPersistence`: both write rounds through the one
  state mapper, and the visit is stamped in `:domain` before either sees the state. No mirrored
  edit; the registry row is unchanged.
- `GitTaskRepository` ↔ `GitObjectsTaskRepository`: in groups 1 to 7 both receive the state a
  transition computed, and the only edit at both ends is the import of the moved outcome type.
  Group 9 changes that; see the amended entry below.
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
- The format version 2 is written and gated by the state mappers alone, and both task
  repositories and both round writers go through them. No pair.
- `GitTaskRepository` ↔ `GitObjectsTaskRepository` (amended): D17 takes the rule of every
  lifecycle event out of both ends, into `TaskRun.handle` behind the shared `LifecycleWrite`.
  What stays mirrored is the medium's own work. Task 9.6 rewrites the `Kept in sync with`
  marker of both classes to say so, and `LifecycleWriteParitySpec` holds the pair.
- `TaskRun.handle` serves `run` and `take` on both media. It adds no second implementation.
- The sentence of the park comment and its copy in `docs/guides/operator-guide.md` are a text and
  its documentation. The guide was edited with this decision, on 2026-12-18.

**D12. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `Advancement`, next position | `Position` | the pipeline definition | `TaskState` pass and approval transitions; `Engine.java` reads the recorded position | `Advancement.nextStage` call in `Engine.java`; `TaskState.advanceTo` | `TaskState` has no method taking a `Position`; `PositionOwnerBoundarySpec` bans `new Position.` outside `Advancement`, `TaskState` and the state mapper |
| `Advancement`, start position | `Position` | the pipeline definition | `ContainerTerminalDrive`, `TaskTierLaw`, `HostResumeMechanics`, `ContainerResumeRunner`, `AdHocTaskSynthesizer`, `TakeContainerFreshClaim`, `TakeFreshClaim`, `TrackerTaskSynthesizer`, `ContainerTipReader` | `stages().getFirst()` in those files; `TaskState.atStageStart(String)` | the same spec bans `stages().getFirst()` outside `Advancement` |
| `TaskState`, current visit | visit number and opening (a value type) | none | the state mapper; `BranchTipFactsReader`; `TrackerAdvisoryNote`; `Engine.resumedFrom` | the `PASSED` test in `startOfStage`; the "no rounds and a decision" tests in the two readers; the legacy read of the state mapper and the legacy arm of the facts reader (group 11) | `VisitRecordBoundarySpec` scans for the old tests, with no exemption but the display-only readers it lists |
| `TaskState`, visit-opening transitions | `TaskState` | none | `TaskRun.handle` alone | `resetAttempts()`; the body of `approveGate`; the six calls of `resumed()` and `decided()` in `:application`, the call in `DecisionTransition.acted`, the call of `approved` in `CheckpointApproval` | the old methods no longer exist; `resumed()`, `decided()` and `approved(PipelineDefinition)` are package-private |
| `TaskState`, attempt exhaustion | `boolean` from a query; the limit stays an `int` the stage resolves | none | `EnginePreflight`; `StageAttemptLoop` | the two comparisons of `attemptsUsed` with the limit | `VisitRecordBoundarySpec` bans a comparison of `attemptsUsed()` outside `TaskState` |
| `TaskRun.handle`, what a lifecycle event changes | `RunChange` (sealed) | none: a pure function of the run and the command | `LifecycleWrite`, for both task repositories; `EscalationResume.decide`, as a preview before its write | `OutcomeClearingTaskJson`; the refusal tests of `ResumedWriteCheck` and `CheckpointApprovalCheck`; the last-escalation carry and the pending-mark rule in both `recordOutcome` bodies; the four port methods that took a state the caller had computed; the two `instanceof` tests of a question in `EscalationResume.decide`; the switch of `TakeDecisionResume.resume`; the outcome test of `resumeReturned` | the port has no method that takes a `TaskState` but `createTask`; the three transitions are package-private; `LifecycleWriteBoundarySpec`; `EscalationClassificationBoundarySpec`. Exemption: `ResumeDecisionGuard` words the refusal per outcome for the operator, and `ResumeDecisionGuardRuleSpec` asserts that it refuses exactly where `ReturnWithReply` is refused |
| `TaskRun.replyRequired` | `boolean`. A primitive, read only to choose one of two sentences; the decision itself travels as `RunChange` | none | `TaskRun.handle`; `EscalationParkComment` | none; the sentence was one constant | `EscalationClassificationBoundarySpec` |
| `TaskRun.runState`, where a readable run stands | `RunState` (sealed) | none | `BranchShapeClassifier`; `TakeLoadedBranchRoutes.route`; every reader of a run state listed in task 12.2 | the content facts of `BranchTipFacts` (`recordedOutcome`, `recordedPosition`, `roundsRecorded`, `visitOpening`) and `RecordedTerminal`; the ordered `if` chain of `TakeLoadedBranchRoutes.route` | `BranchTipFacts` carries the run and no content fact; `RunStateIdentitySpec` |
| `TakeOutcomeMapper.parkReason` | `ParkReason` | none | `TakeOutcomeMapper.map`; `TakeEscalationExit`; `EscalationParkComment`; `TakeLoadedBranchRoutes.isEscalationDecision`; the guard of `TakeDecisionResume.resume` | the `instanceof` chain of `isEscalationDecision`; the `default` arm of `TakeDecisionResume.resume` | `EscalationClassificationBoundarySpec`; `ReturnRuleParkReasonSpec` |

Identity spec for the first row: `RecordedPositionIdentitySpec` runs a two-stage pipeline on a real
bare origin and asserts that the stage the engine ran second is the stage the pass commit named.

`EscalationClassificationBoundarySpec` (`:bootstrap`) scans the production Java of every module,
comments stripped, for a `case` or an `instanceof` that names a variant of `EscalationReport`. The
files that match must be exactly its list, each with its reason and each asserted reached. The
list on 2026-12-18, after group 9: the two owners (`TaskRun`, `TakeOutcomeMapper`); the word
owner `EscalationKind`; the wire mappers `TaskEscalationMapper` and `status/json/EscalationMapper`;
the renderers `StatusLineFormatter`, `TerminalOutcomeRender`, `StatusTextRenderer`, `OutcomeLines`
and `EscalationParkComment`, which read the fields of one kind to print them; `DecisionBuilder`,
which reads the question a decision answers; and `EscalationResume` with `RunnerOutcomeLoop`, for
the `PipelineMismatch` rule of `run` alone. `TakeLoadedBranchRoutes` and `TakeDecisionResume` are
not on it.

**D13. Deferrals of archived proposals.**
- `make-checkpoint-gate-durable` NG2, "giving recorded rounds a stage identity": taken up. D2
  gives each round its visit.
- `make-checkpoint-gate-durable` NG5, no round sequence number: kept (proposal NG6).
- `make-checkpoint-gate-durable` NG6, the trace path: re-deferred (proposal NG5).
- `harden-verification-integrity` NG11, no new branch shape while the records stay on the task
  branch: kept. D19 adds the run state `Aborted`, and that is no new shape of the pair of the
  branch and its register: it gives its own name to one of the three outcomes `Parked` covered,
  with the recovery owner, the disposition and the foreign-range rule that outcome had. No
  frozen state exists after this change that did not exist before it.
- `fix-envelope-medium` NG1, one write path for the host and the container lifecycle commits,
  deferred there to "a separate change" with no condition: met in part and re-deferred (proposal
  NG8). D17 takes the rule of every lifecycle event out of both task repositories. The medium's
  own steps stay a declared pair: the host writes through the task worktree and the container
  builds from objects.
- `fix-untruthful-operator-reports` NG11, the stop and verdict words: not met; no constant added.

**D14. The record of the decision.** `docs/adr/0024-stage-transitions-by-signal.md` records that
pipelines stop being forward-only, the evidence for it and the two-change order. It is written
here because this change is the first to cite it; `add-signal-transitions` extends it.

**D15. Below 1.0.0 a format may break, and the release notes say how to move (2026-12-18).** The
project is at 0.1.0, which is public. By semantic versioning a major version of 0 promises no
compatibility, so an incompatible change of the task branch format is allowed in any release
before 1.0.0. From 1.0.0 on it waits for the next major version. Two duties come with it. The
format's version number is raised, so that the existing gate refuses an old branch by its number
and no reader guesses. The release notes of that release say what changed and how to move from
the previous release. `docs/adr/0025-breaking-changes-below-1-0.md` records this, because the
policy outlives the change. It does not touch `docs/adr/0016-json-contract-versioning.md`, which
governs the four JSON contracts scripts read. *Rationale:* a legacy read is code kept for
branches nobody has. The one consumer today is the factory's own self-hosting, and its tasks in
flight are finished or restarted before the runner is upgraded. *Alternative rejected:* keep
compatibility across 0.x releases. Every format change then carries a second reader and its
specs for good.

**D16. The park comment says whether a reply is required (2026-12-18).** Signatures as they
stand: `EscalationParkComment.compose(EscalationReport escalation, List<Decision> decisions, String note)`;
`TakeDisposition.refuseParked(ParkReason reason)`.
- `EscalationParkComment` chooses the last sentence from the park reason and, for `ESCALATION`,
  from `TaskRun.replyRequired`. A question keeps "Reply in the tracker and move the task back
  to ready to continue." Any other `ESCALATION` park ends with "Move the task back to ready to
  continue. A reply in the tracker is optional and is recorded as a decision." The `INFRA`
  sentence is unchanged.
- `TakeDisposition.refuseParked` knows the park reason only, since the tracker port gives no
  report there. Its `ESCALATION` sentence becomes "An escalation is recorded; reply in the tracker
  if it asks a question, then move the task back to ready."
- The javadoc of `ParkReason` (`:gnomish-plugin-api`) says today that `ESCALATION` means "a human
  decision is needed" and names two kinds. It is corrected to the glossary entry of D10.
- `docs/guides/operator-guide.md` shows the comment and describes the return. Both places were
  edited with this decision.

*Rationale:* the comment told an operator to reply where `TakeDecisionResume` continues on the
return alone. *Alternative rejected:* one neutral sentence for every kind. The operator who must
answer a question would no longer be told so.

**D17. The task run is one value, and a lifecycle write asks it what the event changes
(2026-12-18).** This takes up what the first form of the proposal deferred as NG2.

What the code does today, read on 2026-12-18. The port takes a state the caller computed:
`appendDecision(String taskId, Decision decision, TaskState resetState)`,
`approveCheckpoint(String taskId, Position.AwaitingApproval gate, TaskState approved)`,
`resumeFrom(String taskId, TaskState reset)`,
`recordOutcome(String taskId, TaskOutcome outcome, TrackerWrite trackerWrite)`. Each of
`GitTaskRepository` and `GitObjectsTaskRepository` then reads `task.json` at the registered
commit and applies the rule of the event itself. `OutcomeClearingTaskJson` clears the outcome and
the mark and appends the decision. `ResumedWriteCheck.requireRecordedOutcome` refuses a return
when no outcome is recorded. `CheckpointApprovalCheck.requireAdmitted` refuses an approval away
from its gate. Both `recordOutcome` bodies carry the last escalation forward and compute the
mark, in two copies (`GitTaskRepository.java:214`, `GitObjectsTaskRepository.java:255`). The
adapter holds these rules because the caller's state comes from an earlier read, and only the
writer sees the commit it replaces.

The decision:

- `TaskRun` in `domain.engine` holds `TaskContext context`, `TaskState state`,
  `@Nullable RecordedOutcome outcome`, `@Nullable EscalationReport lastEscalation` and
  `boolean trackerWriteOwed`.
- `RunCommand` is a sealed type of the lifecycle events: `ReturnWithReply(Decision)`,
  `ReturnWithoutReply()`, `ArbiterDecided(Decision)` (row 7), `Approve(Position.AwaitingApproval,
  PipelineDefinition)` (row 11) and `End(RecordedOutcome, TrackerWrite)` (rows 6, 8, 12, 13 and the
  completed and paused outcomes). `TrackerWrite` moves from `app.port` to `domain.engine`.
- `TaskRun.handle(RunCommand)` is pure and returns one `RunChange`: `Applied(TaskRun)`,
  `Unchanged(TaskRun)` for an `End` the run already records, `StillAsked(DecisionNeeded)`, or
  `Refused(RunRefusal)`. `RunRefusal` names why: no outcome to consume, not at that gate, the
  outcome is no escalation, an outcome is recorded.
- The port becomes `createTask` as it is and `RunChange apply(String taskId, RunCommand command)`.
  `confirmTerminalWrite` and `finishCleanup` of `TaskLifecycleStore` stay: they are steps of the
  delivery sequence, and no row of the state table names them.
- `LifecycleWrite` in the git adapter package is the one place both repositories write through.
  It reads the two documents at the registered commit, builds the run, calls `handle`, and for
  `Applied` hands back the two documents and the `TaskLifecycleEvent` of the command. Each
  repository keeps what is its medium's: the range closing, the worktree or the tree edits, the
  compare-and-swap of the ref transaction. A decision made on a commit another writer has since
  replaced never lands, because the transaction holds the commit the decision was read from.
- The domain port `DecisionRound.record(String taskId, Decision decision, TaskState reset)`
  becomes `TaskState record(String taskId, Decision decision)`, and `DecisionTransition.acted`
  continues from the state it returns.
- A run is built from what a load already holds, by the record's own constructor and no rule:
  `TaskRecord` (`app.port.git`) gains `TaskRun run(TaskState state)`, and `ResumedBranch` gains
  the same method over its own accessors. `LifecycleWrite`, `BranchTipFactsReader` and the
  container `run` resume, which holds a `TaskRecord`, use the first. The host `run` resume and
  the `take` routes, which hold a `ResumedBranch`, use the second.
- A caller that needs the answer before it may write asks `handle` on the loaded run. The one
  such caller is `EscalationResume.decide`, which must answer before the kept box is disposed.
  Its signature today is `decide(TaskOutcome.Escalated escalated, @Nullable String decision)`,
  and the class holds a console, a clock and a return path, no branch. It becomes
  `decide(TaskRun run, TaskOutcome.Escalated escalated, @Nullable String decision)`. Its two
  callers pass the run: `GitResumeContinuation.resumeEscalated` from its `ResumeBootstrap`, and
  `ContainerResumeOutcomes` from the `TaskRecord` and the `TaskState` it is handed. The outcome
  value stays a parameter because `DecisionRequiredException` and the decision builder take it.
  The write decides again on the tip.
- The refusals keep their exceptions and their catalogued lines (`ResumedWriteRefusedException`,
  `CheckpointApprovalRefusedException`, `CHECKPOINT_APPROVAL_REFUSED`). `ResumedWriteCheck` and
  `CheckpointApprovalCheck` keep the log lines and lose the tests.

Classes this decision deletes, with their duties and carriers (`design-decisions.md`):

| Deleted | Duty today | Carrier |
|---|---|---|
| `OutcomeClearingTaskJson.of` | clear the outcome and the mark, carry every other field | `TaskRun.handle`; the birth facts and the interrupted-round denials are carried by `LifecycleWrite` from the tip's document |
| `OutcomeClearingTaskJson.withDecision` | the same, and append the decision | `TaskRun.handle` |
| the test of `ResumedWriteCheck.requireRecordedOutcome` | refuse a return when the tip records no outcome | `RunRefusal`, mapped to the same exception by `LifecycleWrite` |
| the test of `CheckpointApprovalCheck.requireAdmitted` | refuse an approval away from its gate; its second half, "the approved state is at no gate", guarded a state a caller computed and has no subject left | `RunRefusal`, mapped to the same exception and the same WARN |
| the carry and the mark in both `recordOutcome` bodies | last escalation; mark owed unless aborted | `TaskRun.handle(End)` |
| `TaskRepository.appendDecision`, `approveCheckpoint`, `resumeFrom`, `recordOutcome` | callers: `DecisionLog`, `EscalationResume`, `TakeDecisionResume`, `HostResumeMechanics`, `ContainerResumeMechanics`, `TakeResumeRunner`, `TakeContainerResumeRunner`, `CheckpointApproval`, `TakeLoadedBranchRoutes`, `GitOutcomeRecorder`, `ContainerRunTermination`, and the decorators `PushBestEffortTaskRepository` and `PushBestEffortTaskLifecycleStore` | `apply` |

Crash consistency. No durable step is added, removed or reordered: each command lands the one
commit its port method landed, under the same event and the same register transaction. The kill
windows and their shapes are those of `docs/adr/0003-crash-consistency.md`, and the kill-point
matrix is the proof (NFR-R1). The identity spec is `LifecycleWriteParitySpec`: for each command,
the host medium and the object medium land the same two documents on a real bare origin.

*Alternative rejected:* load the run, change it in the caller and save it with the commit it was
loaded from as the expected value. Between a load and a write one pickup makes other writes of
its own (the receipt of a park, a re-driven acknowledge), so every caller would thread a revision
through them. Deciding inside the write needs no revision. *Alternative rejected:* one type for
the whole of `task.json`, birth facts included. `BasePin` is a type of `app.port.git` that
`:domain` cannot see, and those facts take part in no transition. *Alternative rejected:* the
engine works on `TaskRun` instead of the context and state it passes through a run. Inside one
run no outcome is recorded, so the pair is the run; the change would touch every engine class
for no rule gained.

**D18. A round and its outcome stay two commits (2026-12-18).** The session of 2026-12-18
considered landing the outcome in the round's commit, to close the window between the two.
It is rejected. The window is already a named state with one owner: the round commit records the
stop, the position or the spent counter, and a pickup that finds no outcome raises the same
outcome from that record through the function the live path uses (`StopEscalation`,
`TaskState.attemptsExhausted`, the gate position; crash-consistency items 12 and 14). The fact is
recorded, not inferred. One commit would remove no scenario of "One recovery owner per shape" or
"Escalation parks and exits", since a scenario cannot leave a requirement, and it would rework
the round commit of both media, which is the most specified code of the factory.

**D19. A branch shape is the outcome of reading a branch, and a run state is the run's own
(2026-12-18).** Today one sealed type of thirteen names answers two questions. Six names say why
a copy of a branch cannot be read as a task run (`Bare`, `Unregistered`, `ForeignRange`,
`UnsupportedVersion`, `Corrupt`, `Unknown`), and `Delivered` says that the run is gone. Six say
where a readable run stands. The second group is worked out twice. `BranchTipFactsReader` pulls
four content facts out of the two documents for the classifier. Then `TakeDispositionResume`
sends all six through one arm, and `TakeLoadedBranchRoutes.route` loads the branch and finds the
same answer again, in an `if` chain whose order no compiler checks. The glossary bans three
synonyms to keep the two vocabularies apart, and a scenario asserts that the names do not
collide with domain types. `Parked` covers three recorded outcomes, of which `Aborted` awaits no
human.

- `RunState` is a sealed type in `domain.engine` with seven values, and `TaskRun.runState()`
  answers it: `AwaitingApproval` when the position is a gate, whatever the outcome; otherwise
  `CompletedUncleaned`, `Aborted` or `Parked` from the recorded outcome (`Paused` at a position
  that is no gate reads as `Parked`, as today); with no outcome `InProgress` when a round is
  recorded, `Answered` when none is and a decision opened the visit, and `Created` otherwise.
  The test is of the whole round list, as `BranchTipFactsReader` tests it today, and of the
  state as recorded, before `startOfStage` filters it. `TaskState.recordPassAndAdvance` and
  `TaskState.approved` keep the rounds of the closed visit in the list, so a run that just
  advanced or was just approved holds rounds and no round of its current visit. It reads
  `InProgress`, as it does today (NFR-R1, NFR-O1). The decision and resume transitions empty
  the list, so "no round recorded" and "no round of the current visit" are one fact where
  `Answered` is judged. *Alternative rejected:* `InProgress` only for a round of the current
  visit. A task that passed a stage would then be shown as `Created` in `gnomish tasks`, and
  two kill windows would change their shape.
- The scenario "No shape name collides with a domain type" keeps its two promises about run
  states: a run whose escalation waits is `Parked`, never `Escalated`, and a run a decision
  opened is `Answered`, never `Decision`. `Parked` covers two recorded outcomes, an escalation
  and a pause at a position that is no gate, so it cannot carry the name of one. `Aborted` is
  the one run state that shares its word with an outcome variant (`TaskOutcome.Aborted`,
  `RecordedOutcome.Aborted`), on purpose: the state holds exactly when that outcome is recorded
  at a position that is no gate, so one word names one fact. The promise the scenario loses is
  "no name is shared" for that one word, and what replaces it is that each run state is declared
  once, in `RunState`. The scenario "An outcome awaiting a human at a non-gate position is
  Parked" names both outcomes that read as `Parked`.
- `BranchShape` keeps its name and its meaning in `docs/adr/0003-crash-consistency.md`: what a
  pickup finds, with one recovery owner. Its variants are the six reasons, `Delivered`, and
  `Run(RunState)`. The names of the run states are the words the specs and the operator already
  use, so no reader of `gnomish tasks` learns a new word but `Aborted`.
- `BranchTipFacts` carries `Optional<TaskRun> run` in place of its four content facts.
  `BranchTipFactsReader` builds the run through `StateJsonMapper.fromDto` and
  `TaskJsonMapper.fromDto`, the parse a resume uses (crash-consistency item 14). A tip with
  `task.json` and no `state.json` stays `Run(Created)`, decided in the classifier.
  Today the reader stops at the wire documents (`StateJsonMapper.readDto`,
  `TaskJsonMapper.readDto`) and takes four facts from them. The full parse is stricter: a file
  that reads as a document and fails the mapping to the domain, an unknown word in a round
  record for one, is an unreadable envelope from this change on, and the branch is `Corrupt`
  where it was a run state. That is the intended answer: a resume could not load that branch,
  and the classifier used to say it could. No kill window writes such a file, so NFR-R1 holds.
- The recovery owner, the disposition and the four other queries of `BranchShape` are answered
  for `Run` by the run state. `Aborted` takes the owner and the disposition `Parked` has today.
- The foreign range keeps the rule of D28 of `harden-verification-integrity`, stated by what it
  rests on: a tip above a registered commit whose run state is `Parked`, `Aborted` or
  `AwaitingApproval`. `GitOperatorAdmission` reads an `Aborted` run as it reads a `Parked` one,
  and its line for it is "its run was aborted (Aborted) with nothing above its factory register
  <commit>".
- `TakeLoadedBranchRoutes.route` switches over the run state with no `default`. The mark of an
  owed tracker write stays a fact of the run that the arms read; it is no state.

*Alternative rejected:* keep the thirteen names in one flat type and only compute them from the
run. The reader that wants a run state still names seven shapes that are not one. *Alternative
rejected:* new names taken from the state table ("at stage", "pipeline end"). About 120 lines of
five capability specs and the operator guides use the present words, each for one thing.
*Alternative rejected:* drop the word "shape". It is the term of `docs/adr/0003-crash-consistency.md`
for both media, and the tracker has its own closed set under the same word.

## Risks / Trade-offs

- A task in flight at the upgrade is refused → UX2, and the release notes carry the steps, proved
  by `VersionOneBranchMigrationSpec` on a recorded version 1 branch.
- Groups 4 and 5 built the legacy read that group 11 deletes → the cost is paid once. The fixture
  files of the legacy scenarios become the version 1 branch of the migration spec.
- The three transitions become package-private, and Groovy specs ignore that → a spec in another
  module builds the expected state through `TaskRun.handle`, never through the transition.
- The port changes under about twenty-five call sites and many spec doubles → group 9 adds
  `apply` beside the old methods and moves one command at a time, so every task leaves the build
  green, and deletes the old methods last.
- A reader that named `Parked` for an aborted task now meets `Aborted` → the compiler finds every
  switch, and task 12.2 lists the `instanceof` tests, which it does not check.
- The `Answered` correction changes one classification → both shapes take the same resume route;
  `ResumableShapeSpec` asserts the route is unchanged for the corrected state.
- Twenty files change an import → compile-only edits, done in one task, verified by compilation.
- Groups 7 and 8 may overrun → the cut line in `proposal.md`, "Impact".

## Migration Plan

An operator finishes the tasks in flight before the upgrade, or restarts them afterwards by the
steps of `docs/releases/v0.2.0.md`. An instance of release 0.1.0 and an instance of this release
do not share a task: each refuses the other's branch by its version. The kill windows of every
transition are unchanged: this change adds no durable step and moves none. `gnomish tasks` and
`gnomish status` print `Aborted` where they printed `Parked` for a task whose run was aborted.

**Requirement map.** D1, D2: FR1, FR2. D3: FR4, NFR-R2, G6. D4: FR3. D5: FR5, FR8. D6: FR6. D7: FR7. D8: FR9, FR11, G5. D10: FR10. D15: FR13. D16: FR12, UX3. D17: FR14, G2. D18: NFR-R1. D19: FR15, FR16. D11 to D14 serve every requirement.
