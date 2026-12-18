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

The box is an entity of the sandbox context with states of its own. Its state diagram and
transition table are in `docs/adr/0021-one-box-per-attempt.md`, which D21 and D22 extend with
the operator's rows and the row that enters Remnant from a refused removal.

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
adapter, twice where the two media did not share a helper. Without the disposal of a kept box
before a lifecycle write (D20) what is left is the preparation every resume of an interrupted
visit already runs. Its cost per return is one salvage helper, which finds nothing owed for a
round that closed, and one read of the task's round history when a box was found.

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
- The three entries below belong to the sandbox context of the glossary.
- **Box inventory**: every Docker object on a host that carries the factory's ownership label,
  of every project, grouped into boxes by their stamp. Printed by `gnomish boxes`. *Not:* the
  kept inventory of the `serve` snapshot, which lists one project's kept environments.
- **Box removal**: the operator's removal of whole boxes through `gnomish boxes rm`, by a scope of
  one task, one project or the whole host. *Not:* a disposal, which a factory process decides;
  *not:* `--discard-work`, which drops the leftovers of an interrupted round at a resume.
- **Remnant** (corrected): the objects of a box that are left when some are gone: after a kill
  inside a creation or a disposal, after a removal the runtime refused, or after a removal by
  hand.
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
- `GitResumeContinuation` ↔ `ContainerResumeOutcomes` (D20): both markers say that the container
  arm disposes the kept box before any branch write, and both name `EscalationResume#land`. What
  stays in step is the four outcome arms and the one lifecycle commit each continuing arm lands
  before the engine runs. What differs after D20 is that the container arm starts its
  continuation with `ContainerResumePreparation.prepare`, after that commit, where the host arm
  has its worktree. Task 9.1a rewrites both markers, and task 9.2 the name of the method.
- The walk of a task's round history gains a second consumer in D20, the identities a kept guard
  is merged against, beside the usage report. It is one walk with two consumers, no pair.
- `TaskRun.handle` serves `run` and `take` on both media. It adds no second implementation.
- The removal of D21 and the sweep's removal are one path: both read the guard through
  `SweptGuardRead` and remove through `ContainerEnvironmentDisposal`. They differ in who judges,
  the operator's scope or the decision matrix. No second implementation.
- `ContainerEnvironmentDisposal` and `WorktreeEnvironmentDisposal` implement one port. D22
  changes the container side inside its adapter and leaves the port as it is, so the host side
  is untouched.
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
| `TaskRun.handle`, what a lifecycle event changes | `RunChange` (sealed) | none: a pure function of the run and the command | `LifecycleWrite`, for both task repositories, and no other caller (D20) | `OutcomeClearingTaskJson`; the refusal tests of `ResumedWriteCheck` and `CheckpointApprovalCheck`; the last-escalation carry and the pending-mark rule in both `recordOutcome` bodies; the four port methods that took a state the caller had computed; the two `instanceof` tests of a question in `EscalationResume.decide`; the switch of `TakeDecisionResume.resume`; the outcome test of `resumeReturned`; the preview of the first form of D17 | the port has no method that takes a `TaskState` but `createTask`; the three transitions are package-private; `LifecycleWriteBoundarySpec`; `EscalationClassificationBoundarySpec`. Exemption: `ResumeDecisionGuard` words the refusal per outcome for the operator, and `ResumeDecisionGuardRuleSpec` asserts that it refuses exactly where `ReturnWithReply` is refused |
| `ContainerResumePreparation.prepare`, what becomes of the boxes an earlier tenure left | `@Nullable PendingVerification`, the existing answer of the preparation | a container runtime, the claim of the task, and a tip with no recorded outcome | `TakeContainerResumeRunner.resumeWithoutDecision` and `ContainerResumeOutcomes.resumeFromRecordedPosition`, which call it today; `TakeContainerResumeRunner.resumeDecided`, `ContainerResumeOutcomes.resumeEscalated` and `ContainerResumeOutcomes.resumePaused`, which gain the call (D20) | the five disposals before a lifecycle write (`ContainerResumeMechanics.resumeFrom` and `approveCheckpoint`, `TakeContainerResumeRunner.appendDecision`, `ContainerResumeOutcomes.resumeEscalated` and `resumePaused`); the `beforeWrite` parameter of `CheckpointApproval.approve` and `continuePause` | `KeptBoxSettlementBoundarySpec`; the kill-point spec of D20 |
| `TipRecordedDenials`, which denials the task's record already reports | `Set<DenialIdentity>` | the factory clone; no box and no claim | the settlement of a kept box, through the supplier `ContainerTipReader.recordedDenials` hands the box seam | none: the read of the tip stays, and the round history is added to it (D20) | `KeptGuardDenialsStepSpec`, the third premise of D20; `GuardLogReadOwnerSpec` already keeps the guard's read in one place |
| `ContainerEnvironmentDisposal`, whether a box is gone | `Disposal` (sealed: `Gone`, `Left`) | a container runtime | `ContainerTaskExecutionEnvironment.dispose`; `KeptBox.dispose`; `SandboxLifecycleActions`, for the sweep and the aged reaper; the removal of `BoxInventory` (D21, D22) | the unconditional `disposed` line; the read-back of `SandboxLifecycleActions` (`gone`, and the read after the key disposal) | the return type; `BoxDisposalOwnerSpec` in `:bootstrap` bans `removeContainer`, `removeVolume` and `removeNetwork` of `DockerCommands` outside `ContainerEnvironmentDisposal` and the files it lists with a reason, each asserted reached |
| `BoxInventory`, what the factory left on a host and what the operator removes | `InventoriedBox`, `BoxRemovalReport` | a container runtime, and no project directory | the `boxes` command alone | none: the listing by label in the operator guide was the only way | the port has no method that takes an object name or a raw key; `BoxScope` has one factory; the two JSON contracts each have a reference file |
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
  the same method over its own accessors. `LifecycleWrite` and `BranchTipFactsReader` use the
  first. The `take` routes, which hold a `ResumedBranch`, use the second to read the run state
  (D19).
- No caller asks `handle` (amended 2026-12-18, D20). A caller applies the command and reads the
  answer of the write. The first form of this decision let `EscalationResume.decide` ask `handle`
  on the loaded run as a preview, because the container medium disposed the kept box before the
  write and had to know the answer first. D20 moves that disposal after the write, so the reason
  is gone. Today the class has `decide(TaskOutcome.Escalated escalated, @Nullable String decision)`
  and `static land(TaskRepository repository, String taskId, RunnerOutcomeLoop.Resumption
  resumption, @Nullable String decision)`. They become one method,
  `resume(TaskRepository repository, TaskOutcome.Escalated escalated, @Nullable String decision)`,
  which returns the `Resumption`. It keeps the `PipelineMismatch` test, builds `ReturnWithReply`
  through the decision builder or `ReturnWithoutReply`, applies it, and switches over the answer
  with no `default`. `StillAsked` restates the question and throws `DecisionRequiredException`.
  `Applied` gives the `Resumption` from the applied run. `Unchanged` cannot arise for a return
  and throws `IllegalStateException`. A refusal arrives as the exception the write throws. Its
  two callers are `GitResumeContinuation.resumeEscalated` and
  `ContainerResumeOutcomes.resumeEscalated`.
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

Crash consistency. No commit is added or removed: each command lands the one commit its port
method landed, under the same event and the same register transaction. One step moves, in the
container medium only: the settlement of the kept box, which D20 puts after the write. The other
kill windows and their shapes are those of `docs/adr/0003-crash-consistency.md`, and the
kill-point matrix is the proof (NFR-R1, NFR-R3). The identity spec is `LifecycleWriteParitySpec`: for each command,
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

**D20. A kept box is settled after the lifecycle write, by the preparation of the continuation
(2026-12-18).** Driven by FR17, NFR-R3 and G9. Task 9.2 found the defect this decision removes.

What the code does today, read on 2026-12-18. In the container medium a caller disposes the kept
box of a parked task before the lifecycle write that continues the task. Five sites do it:

| Site | Before which write |
|---|---|
| `ContainerResumeMechanics.resumeFrom` (`A/ContainerResumeMechanics.java:76`) | the return with no reply |
| `ContainerResumeMechanics.approveCheckpoint` (`:63-68`), through `beforeWrite` | the approval |
| `TakeContainerResumeRunner.appendDecision` (`A/TakeContainerResumeRunner.java:127`) | the return with a reply |
| `ContainerResumeOutcomes.resumeEscalated` (`A/ContainerResumeOutcomes.java:101`) | either return of `run` |
| `ContainerResumeOutcomes.resumePaused` (`:134`), through `beforeWrite` | the approval or the return of `run` |

The write decides after the box is gone. A write that answers `StillAsked`, or that refuses,
leaves a parked task without the box its operator may inspect. `CheckpointApproval.approve` says
so in its own javadoc: a repository refusal comes after `beforeWrite`, "so the box is already
disposed by then". Task 9.2 would have added a sixth case: `TakeDecisionResume` puts an unanswered
question again and writes nothing today, and through `apply` it would reach
`ContainerResumeMechanics.resumeFrom` and lose the box. The disposal can also land a commit of its
own, the denials commit of `KeptGuardDenialsStep`, so a durable step ran before the decision.

Why the disposal came first. The requirement "Kept box excludes factory-side branch commits"
(`sandbox/execution-environment`, FR17 of `harden-task-branch-contract`) says that the box's clone
cannot learn of a factory commit and that a later harvest from it would diverge. That premise no
longer holds. A kept box is never started again, and no commit object of a box enters the branch
(`docs/glossary.md`, "Kept box", "Salvage"; design D12, D20 and D21 of
`harden-verification-integrity`). The salvage joins the box's content onto the branch tip, and it
owes nothing when the branch already contains the box's `HEAD` (`G/SalvageImport.java:19`). The
denials commit stands on any tip that holds a task envelope, records no outcome and moves no
position (`A/port/git/InterruptedRoundDenialsWrite.java:16-21`). So nothing forces the box to go
before the write.

The decision:

- No step removes a kept box before a lifecycle write. The five disposals above are deleted, and
  `CheckpointApproval.approve` and `continuePause` lose their `beforeWrite` parameter. Their
  signatures today are `approve(TaskRepository repository, String taskId, TaskState gated,
  PipelineDefinition definition, Runnable beforeWrite)` and `continuePause(TaskRepository
  repository, String taskId, TaskState recorded, PipelineDefinition definition, Runnable
  beforeWrite)`.
- A write that answered `Applied` leaves a tip with no recorded outcome. Its continuation is the
  resume of such a tip, and it starts with the one preparation that resume already has:
  `ContainerResumePreparation.prepare(SandboxRunSupport support, boolean discardWork, Position
  position, String taskId)`, called with the position of the applied run. The live path and the
  recovery path are then one path (crash-consistency item 14).
- The preparation keeps its rule. It reads each box an earlier tenure left, salvages what the
  branch does not hold, records the denials of its guard that no record reports, and disposes the
  box. Under `--discard-work` it disposes without a salvage. For the box of a round that closed
  the salvage owes nothing, because the round's closing commit took the box's `HEAD`.
- Past the pipeline's end the preparation changes (amended 2026-12-18, after the review of this
  decision). Today it returns at once there (`A/ContainerResumePreparation.java:63-65`), and the
  box was meant to go with the task's delivered cleanup. That holds for `take`, whose completion
  calls `DeliveredCleanup` (`A/TakeContainerEngineExecution.java:179`). It does not hold for
  `run`: its completion disposes only the box this run created
  (`A/ContainerTerminalDrive.java:116-120`), and a run that approved the last gate created none.
  So when the position is past the pipeline's end and the register names no interrupted
  verification, the preparation calls `support.disposeExistingEnvironment()`: the guard is read,
  its unreported denials are recorded, and the box goes with no salvage, because no round is
  left whose work a salvage would join. The delivered cleanup of `take` then finds no box.
- A park may record an outcome with no closed round. An executor that could not run escalates
  with no round recorded (`EscalationReport.CannotExecute`), and the box of that round may hold
  work no commit took. Today the return disposes it unread. From this decision on the
  preparation treats it as it treats the box of an interrupted visit: the salvage commit lands
  above the commit that records the return. A salvage the gnome range rule refuses ends the
  pickup as a boundary violation does today, and the operator's way out is `--discard-work` or
  `gnomish boxes rm`.
- A write that answered `StillAsked`, or that refused, has no continuation. The box stays as it
  was, guard included.
- `DeliveredCleanup` and the `--discard-work` arm of the preparation keep their disposal. Each
  runs after the commit it follows, or follows none.

The sequence of a container return, with its kill windows:

| # | Durable step | A kill after it leaves | Owner of the recovery |
|---|---|---|---|
| 1 | the lifecycle commit (resumed, decision or approval), pushed best-effort | a run with no outcome, and the parked round's box still kept | the resume route of that run state, which starts with the preparation |
| 2 | the denials commit, when the guard holds a denial no record reports | the same run, the box still kept, the denials recorded | the same; a second read of the guard adds nothing |
| 3 | the disposal of the box | the same run and no box | the same; the preparation finds nothing |
| 4 | the first round of the continuation | (the windows of a round, unchanged) | unchanged |

Window 1 is the state a process death before its first round leaves today, so no shape is added.
The window this decision removes is "the box is disposed and the lifecycle commit did not land":
a parked task with no box. The constructive step now comes before the destructive one
(crash-consistency item 5).

What a kept guard is merged against (added 2026-12-18, after the review of this decision). A kept
guard is read from its beginning, and the denials the task already records are dropped by their
identities. Today those identities come from the tip alone: the round records of its
`state.json`, a cannot-execute escalation and the interrupted-round denials of its `task.json`
(`G/state/RecordedDenialIdentities.java:36-47`, through
`TipRecordedDenials.recorded(BranchTipSource source)` and
`ContainerTipReader.recordedIdentities(GitProcessRunner runner, Path cloneDir, String taskId)`).
That was enough while the box went before the write. A return of an escalation empties the round
list (`TaskState.resumed`, `TaskState.decided`), so after the write the tip no longer holds the
records of the parked round, and every denial that round reported would read as unreported and
be written a second time, as a denial of an interrupted round.

- A denial counts as recorded when the tip records it, as today, or when a round record of any
  commit of the task's own history carries its identity. The history is the range
  `UsageHistoryWalker` walks: the first-parent line from the task's base commit to its
  registered commit, the commits that touch `state.json` (`TaskHistory.revisions()`).
- `TipRecordedDenials` stays the one owner of that answer. The listing of the commits and the
  read of `state.json` at each are today private to `UsageHistoryWalker`
  (`stateTouchingCommits`, `readStateAt`). This decision gives them a second consumer, so they
  move into one walk both use (`manual-sync-pairs.md`, preference 1).
- The read stays best-effort, as `ContainerTipReader.recordedIdentities` is today: a history
  that cannot be listed leaves the identities of the tip, and a duplicate reaches the record,
  never a silence. The history is read only when the settlement found a box.
- *Alternative rejected:* read the identities at the parent of the commit that opened the
  visit. After a kill the tip may be a denials commit, so the reader would have to search for
  that parent, and the search is the walk with a rule about where to stop. *Alternative
  rejected:* carry the identities of the emptied rounds in `task.json`. It adds a field to the
  format for a value the history already holds.

Three premises are asserted before any production code moves, as features task 9.1a writes
first. A salvage over the kept box of a round that closed lands no commit and disposes the box. A
denials commit lands on a tip whose last commit is a resumed, a decision or an approval commit. A
kept guard whose denials a closed round recorded yields no denials commit after a resumed commit
or a decision commit emptied the round list; this one is red until the history is read. If the
first or the second fails, the task stops and reports it under `.claude/rules/spec-mismatch.md`.

Enforcement. `KeptBoxSettlementBoundarySpec` in `:bootstrap` scans `application/src/main` and
`bootstrap/src/main`, comments stripped, for `disposeExistingEnvironment`. The files that match
must be exactly `ContainerResumePreparation`, `DeliveredCleanup`, the port `SandboxRunSupport` and
its implementation `ContainerRunSupport`, each asserted reached. `LifecycleWriteBoundarySpec`
allows `.handle(` of a `TaskRun` in no file of `application` or `bootstrap`. The kill-point spec
kills after step 1 for each of the three commands, runs the pickup, and asserts that the box is
settled once, that each denial is recorded exactly once and that a second pass changes nothing.
Its recovery ends at the preparation and runs no round: the daemon-free matrix cannot close a
container round (`ResumedKillPoints` is host-only for that reason), and the three facts are all
true before the first round opens. The decision and the approval have container rows in
`TransitionKillPointSpec`; the return with no reply gains one, with that limit stated.

Lock scope. The task is claimed for the whole sequence, so no second process writes beside it.
No lock in the JVM is taken.

*Rationale:* an effect that cannot be undone belongs after the point where the decision is
durable, and it must be safe to repeat. The saga literature puts steps that cannot be compensated
after the pivot. Kubernetes records the deletion first and lets a controller clean up from the
state it observes, not from the transition it saw. The project's own rule says the same
(crash-consistency item 5). *Alternative rejected:* each caller asks `handle` on its loaded run
and disposes only for `Applied`, which the escalation of task 9.2 proposed for one site. It is a
check before a use that decides again (CWE-367): the disposal moves the tip the preview was read
from, the five sites each repeat it, and a refusal by the write still comes after the box is
gone. *Alternative rejected:* one decorator of the container's task repository that asks, disposes
and then writes. It gives the sequence one owner and keeps the order, so the same window stays
and a repository gains an effect on a container. *Alternative rejected:* a hook the write runs
between its decision and its ref transaction. The disposal's own commit would move the tip under
the transaction. *Alternative rejected:* dispose the parked round's box unsalvaged after the
write, by a step of its own. A kill before that step would hand the box to the preparation
anyway, so one box would have two fates by where the process died.

**D21. The operator is the last actor of a box: `gnomish boxes` (2026-12-18).** Driven by FR18,
FR19, FR20, FR22, UX5 and G10.

What was found on 2026-12-18. A `gnomish run` in a trial copy of a project ended with an
escalation and kept its round box, as designed. Nobody ran the factory in that copy again. The
operator removed the container and the network with `docker`, and the volume stayed. No factory
command shows what the factory left on a host, and none removes it.

The class. `docs/adr/0021-one-box-per-attempt.md` gives a box in the states Kept, Remnant and
Orphaned two actors that move it on: the next owner at resume, and the sweep. Both are processes
of the box's own project, because the sweep acts only on its project's identity (requirement
"Project scoping"). A project in which no factory process runs again has neither: a deleted
clone, a trial copy, a project moved to another host. Its boxes then have no actor, and a crashed
run's container keeps running. The operator's own removal goes object by object. It reads no
guard, and it leaves a remnant when one object is forgotten.

The automatic side was checked against how comparable systems clean up (the Kubernetes garbage
collector and its finalizers, the Testcontainers reaper, `docker prune`). It already does what
they advise: it acts only on what the factory stamped at creation, it judges ownership from a
recorded stamp and never from a name, it has a minimum age and a retention age, it removes
nothing when it cannot judge, and its removal may be repeated. Two of their rules were missing.
A human had no way to look first and then remove, which this decision adds. A removal that took
only part did not say so, which D22 adds.

The decision. The operator is a third actor, present on every host, and acts through one command.

- `gnomish boxes` prints the box inventory: every Docker object that carries the factory's
  ownership label, of every project, grouped into boxes by their stamp. A row names the project
  identity, the task key, the ownership mode, the role, the condition (running, stopped or
  remnant), which objects exist and the age. It needs no project directory, reads the runtime
  only and changes nothing.
- `gnomish boxes rm` removes whole boxes. It takes exactly one scope: `--task=<key>`,
  `--project=<id>` or `--all`. `--task` may be narrowed by `--project`, and is refused when the
  key names boxes of more than one project and no project is given. `--older-than=<duration>`
  narrows any scope to boxes older than that, by the runtime's own timestamps, as the aged
  reaper measures. The listing takes the same scope and the same narrowing.
- The scope is the operator's consent, and the command acts on it. It has no consent flag: the
  factory's commands never prompt, so a flag that answers a prompt would answer nothing.
  `--dry-run` prints what the same call would remove, and removes nothing.
- A box with a running container is skipped unless `--include-running` is given. With it the
  container is stopped by the runtime's ordinary stop, with its grace period, and the box is then
  removed, so the order running, stopped, disposed holds here too. The condition is read again
  for each box at the moment it is removed, so a box that started after the listing is skipped
  like any running box.
- An object that carries the ownership label and no full stamp is listed as unrecognized and is
  removed only under `--all`, by its own name, as the sweep removes it.
- Before a guard is removed it is read, and what it held is reported in one coded warning. That
  is the rule the sweep already follows and its owner, `SweptGuardRead`. The command reads no
  task branch, as the sweep reads none.
- The removal goes through the owner of D22 and returns when the runtime no longer lists the
  box. Each box is reported as removed, skipped because it runs, or left with the objects that
  remain.
- `--json` prints the inventory, and the report of a removal or of a dry run, as JSON documents
  on standard output. They are two JSON contracts under
  `docs/adr/0016-json-contract-versioning.md`, each with a top-level `version` and a reference
  file: `box-inventory` and `box-removal`. The removal report holds one entry per box with the
  box's identity, a result (`removed`, `wouldRemove`, `skippedRunning`, `left`) and the objects
  left.
- Exit codes: 0 when every box in scope is gone, when the scope matched nothing, and for a dry
  run; 2 for a usage error; 8 for a container runtime that cannot be reached; 4 when an object
  was left. Code 4 is free: the `cli/manual-run` capability retired it and keeps it for a tool
  failure.
- The command touches no task branch and no tracker. A later resume of a task whose box was
  removed starts from the branch, as after the aged reaper.

The model, so that the rule cannot be bypassed from the call site:

| Type | What it is | What it forbids |
|---|---|---|
| `InventoriedBox` (value) | one box as the runtime shows it: its stamp, its condition and the objects present | a box named by a string the caller composed |
| `BoxCondition` (closed set) | `RUNNING`, `STOPPED`, `REMNANT` | a fourth reading of the runtime's state at a call site |
| `BoxScope` (sealed) | `OneTask(task, project or none)`, `WholeProject(project)`, `WholeHost` | an empty scope, or two at once: its one factory refuses both |
| `BoxSelection` (value) | a scope, the age it is narrowed to, and whether running boxes are included | a removal with no scope: it cannot be built without one |
| `BoxRemovalReport` (value) | per box: removed, would remove, skipped because it runs, or left with the objects | a removal whose outcome a caller words itself |
| `BoxInventory` (port in `:application`) | `list(BoxSelection)`, `preview(BoxSelection)`, `remove(BoxSelection)` | a method that takes an object name, a kind or a raw key |

The states and events are those of ADR 0021, which gains the operator's rows: Kept to Disposed,
Remnant to Disposed, and Orphaned or Running to Kept and then to Disposed under
`--include-running`. The ADR's "Never" clause forbids a round box to go from Running straight to
Disposed, with `--discard-work` as its one exception. The command adds no second exception: it
stops the box first.

A box whose task awaits a human is not marked in the inventory. Whether a task waits is known to
its project's tracker, and the command reads none. What a mistaken removal costs is bounded: the
branch is the durable state, and a box holds only what an operator may inspect and the tail of
an interrupted round.

*Rationale:* a state must have an actor that is always there. The project's own processes are
not, and the operator is. The words follow the tools an operator already knows: `rm` removes what
is named and `prune` removes what is unused (`docker`, `podman`), `--dry-run` previews (`kubectl`,
`aws`, `git clean`), `--all` must be written out, and `--json` is the flag `status`, `board` and
`usage` already have. *Alternative zero:* no command. What is left is the listing by label in
`docs/guides/operator-guide-sandbox.md` and `docker rm` by hand, which is what produced the
remnant of 2026-12-18. *Alternative rejected:* a consent flag, `--yes` or `--force`, without
which the command only prints a plan, the first form of this decision. `--yes` answers a prompt
in every tool that has it (`gh`, `apt`), and this command has none. `--force` means "do not
prompt" in `docker prune` and "act on a running container" in `docker rm`, so it would be read
both ways. A call that exits with success and did nothing is also a trap for a script.
*Alternative rejected:* refuse without `--force` or `--dry-run`, as `git clean` does. It guards
against a call with no target, and here the scope is already required. *Alternative rejected:*
the verb `discard`. No comparable tool uses it, and the factory has `--discard-work` for another
thing. *Alternative rejected:* any sweep reaps the aged boxes of every project. It asks nothing
of the operator. It breaks on the task that awaits a human, which only that project's tracker
knows, and on "Project scoping", which exists so that one project never reaches another's boxes.
What is borrowed is the age: `--older-than` lets an operator schedule a host-wide removal under
their own authority. *Alternative rejected:* stamp the clone's path and let any sweep reap a box
whose path is gone. A path on an unmounted disk or on another machine that shares the runtime
reads as gone, and the error direction is a deletion. *Alternative rejected:* `gnomish boxes`
for the current project only. The project that needs it is the one with no clone left to run it
in.

**D22. A disposal answers what it left (2026-12-18).** Driven by FR21 and G10.

What the code does today, read on 2026-12-18. `ContainerEnvironmentDisposal.dispose(BoxName name)`
returns nothing. It runs four removals, each best-effort, and a failed one is logged at DEBUG. It
then logs `container environment <key> disposed` at INFO whatever happened
(`ContainerEnvironmentDisposal.java:71-78`). The sweep does not trust it:
`SandboxLifecycleActions` reads each object back after the call, because "the key-triple path
runs through the best-effort port, which reports nothing". The two other callers,
`KeptBox.dispose` (`KeptBox.java:135`) and `ContainerTaskExecutionEnvironment.dispose` (`:180`),
read nothing back. So a volume the runtime refused to remove is reported as disposed.

The decision:

- `dispose(BoxName)` returns a `Disposal`: `Gone`, or `Left` with the objects that still exist.
  It is judged by what the runtime lists for the box after the four steps, never by the exit
  codes of the steps, so a racing or a repeated disposal still answers `Gone`.
- The INFO line `disposed` is written only for `Gone`.
- Each caller reports `Left` once, on its own plane. The environment's own `dispose()` and
  `KeptBox.dispose` write one coded warning that names the task key and the objects left. The
  sweep turns it into the verdict it already has for a refused removal, and its own read-back is
  deleted. `gnomish boxes rm` prints it and exits with 4.
- The port method `TaskEnvironmentDisposal.dispose(String environmentKey)` keeps its signature,
  since the host worktree implements it too. Inside the container adapter it delegates to the
  method that answers.

*Rationale:* "disposed" was a report that could be false, the class
`fix-untruthful-operator-reports` removed elsewhere. One owner of "is the box gone" also ends the
second implementation the sweep kept for itself. *Alternative rejected:* raise the DEBUG line of
a failed step to a warning. A repeated disposal fails its steps on objects already gone, which is
the expected case, so the line would warn about nothing. *Alternative rejected:* leave it to the
inventory to show remnants. The operator would learn of a failure only by looking.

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
- A return in the container medium now runs a salvage helper over the parked round's box, where
  it disposed the box unread → for a round that closed the helper finds nothing owed, and task
  9.1a asserts that first, as a premise it stops on. For a round that could not execute the
  helper may find work, and the salvage commit lands above the return, as after a process death.
- A kept guard is read after the commit that emptied the round list → the identities come from
  the task's round history, and the third premise of task 9.1a shows the duplicate first.
- A kept box outlives the lifecycle commit until the preparation runs → that is the state a
  process death before the first round already leaves, with the same owner (D20, NFR-R3).
- `gnomish boxes rm --all` removes the boxes of other projects on a shared host, a box whose task
  awaits a human included → `--all` must be written out, `--dry-run` shows each box by project
  and task first, a running box needs `--include-running`, and the cost of a mistake is bounded
  by the branch. Access to the runtime already allows the same with `docker`.
- The two JSON documents are new contracts → they are unreleased until the next tag, so their
  shape may still change in place (ADR 0016).
- Groups 7 and 8 may overrun → the cut line in `proposal.md`, "Impact".

## Migration Plan

An operator finishes the tasks in flight before the upgrade, or restarts them afterwards by the
steps of `docs/releases/v0.2.0.md`. An instance of release 0.1.0 and an instance of this release
do not share a task: each refuses the other's branch by its version. This change adds no durable
step. It moves one, in the container medium: the kept box of a parked task is settled after the
commit that continues the task, and no longer before it (D20). `gnomish tasks` and
`gnomish status` print `Aborted` where they printed `Parked` for a task whose run was aborted.

**Requirement map.** D1, D2: FR1, FR2. D3: FR4, NFR-R2, G6. D4: FR3. D5: FR5, FR8. D6: FR6. D7: FR7. D8: FR9, FR11, G5. D10: FR10. D15: FR13. D16: FR12, UX3. D17: FR14, G2. D18: NFR-R1. D20: FR17, NFR-R3, G9. D21: FR18, FR19, FR20, FR22, UX5, G10. D22: FR21, G10. D19: FR15, FR16. D11 to D14 serve every requirement.
