# Design: single-entry-task-run

Path prefixes used below: `D` = `domain/src/main/java/com/github/oinsio/gnomish/domain`,
`A` = `application/src/main/java/com/github/oinsio/gnomish/app`,
`AS` = `application/src/main/java/com/github/oinsio/gnomish/status`,
`AG` = `adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git`,
`AD` = `adapters/src/main/java/com/github/oinsio/gnomish/adapter`,
`B` = `bootstrap/src/main/java/com/github/oinsio/gnomish/app`,
`BT` = `bootstrap/src/test/groovy/com/github/oinsio/gnomish`.

## Context

The motivation is in `proposal.md`, section "Why". This section holds what the code does today.
It was read on 2026-12-23 in the working copy of `fix-torn-pair-read`. Nothing was run, so group 1
of `tasks.md` measures every consequence before any fix. The places that name the reads of
`task.json` and `state.json` were read again on 2026-12-24, after task 7.4a of
`fix-torn-pair-read` gave both media one read of the two files (`readRecordedTask`, which
answers a `RecordedTask`). The counts in the rationale of D1 and
the exit codes of `gnomish status` were read again on 2026-12-24.

### The two entrances

- `D/engine/TaskRun.java:136-144` (`handle`) is the entrance for five lifecycle commands.
- `D/engine/TaskState.java:123`, `:133`, `:143`, `:188` (`recordUnburnedRound`,
  `recordConsultedRound`, `recordQualityFailure`, `recordPassAndAdvance`), `:159` (`completed`)
  and `:82` (`withPendingPolls`) are public. Their callers are
  `D/engine/StageAttemptLoop.java:147`, `:154`, `:156`, `D/engine/DecisionTransition.java:119-120`,
  `:182`, `D/engine/Engine.java:124`, `D/engine/RoundAsk.java:94`, `:99`,
  `D/engine/PendingRound.java:117`, `:132` and `AG/state/StateJsonMapper.java:121`.
- `D/engine/TaskRun.java:54-65` is a public constructor that checks nothing. It is called at
  `A/port/git/TaskRecord.java:73` and `AD/engine/InMemoryLifecycleEvents.java:63`.
  `ResumedBranch.run` (`A/ResumedBranch.java:104-106`) asks `TaskRecord.run` since
  `fix-torn-pair-read` and calls no constructor.
- `D/engine/Engine.java:39-44` takes a context and a progress. `Engine.resumedFrom` (`:68`) is
  called at `Engine.java:46`, `EnginePreflight.java:57`, `:80`, `:106`,
  `StageAttemptLoop.java:103` and `RoundExecution.java:107-108`. Each caller keeps the recorded
  progress and the normalised one, and picks.
- The pair "context and progress" is a type of its own in `TaskOutcome` (`finalState`,
  `finalContext`), `StageResult.Passed`, `DecisionTransition.Next.Answered`,
  `EnginePreflight.Admission.Admitted`, `A/port/git/DeliveredBranchState.java:18`,
  `A/AdHocTaskSynthesizer.java:161`, `A/take/TrackerTaskSynthesizer.java:61` and
  `A/RunnerOutcomeLoop.java:169` (`Resumption`).
- `AG/BranchStateReader.java:181-188` checks again that an escalated outcome has a last
  escalation, because the constructor does not keep it.

### The three loadings and their answers

| Path | Where the branch is opened | Record with no progress | No record |
|---|---|---|---|
| `take`, host | `A/TakeResumeBootstrap.java:77-108` | the start of the pipeline (`RecordedTask.stateOrStart`, `A/port/git/RecordedTask.java:28-30`, called at `A/TakeLoadedBranchRoutes.java:72`) | an empty answer, routed as delivered (`A/TakeLoadedBranchRoutes.java:64-70`) |
| `run --resume`, host | the same class, through `A/GitResumeRunner.java:83` | an internal error (`A/GitResumeRunner.java:164-167`) | delivered when the shape says so, else an internal error (`:110-112`) |
| `take`, box | `A/TakeContainerResumeBootstrap.java:57-89` | the start of the pipeline, by the same call as the host take, since task 7.4a of `fix-torn-pair-read`. Before it the read threw `MissingObjectException`, which reached the crash arm of `A/ClaimedRunFailureDispatch.java` and charged the abort fuse | a caught `MissingObjectException`, routed as delivered (`:76-86`) |
| `run --resume`, box | `A/ContainerResumeRunner.java:106-139` | the start state is invented whatever the record's outcome is (`:139`, by `RecordedTask.stateOrStart`), and the outcome then decides (the table below) | delivered when the shape says so, else an uncaught `MissingObjectException` (`:124-135`) |

One case is the same on every path since that task. A `state.json` that the registered commit
carries and git did not give is a refusal, and never an absent file:
`BranchTipUnavailableException` on the host (`AG/GitTaskStore.java:111-116`) and
`GitObjectsException` in a box (`B/ContainerTipReader.java:111-123`).

What a box `run --resume` does today with a record and no progress, by the recorded outcome.
The invented state stands at the first stage, so the gate test of `:143` never matches.

| Recorded outcome | What happens | Exit code |
|---|---|---|
| none | the first stage starts (`:149-151`) | the code of the run |
| `Escalated` | the return is applied, and the lifecycle write requires `state.json` at the registered commit (`AG/GitObjectsTaskRepository.java:192`, `AG/TaskLifecycleCommitWriter.java:84-90`). It throws `GitTaskRepositoryException`, "reading state.json" (`A/ContainerResumeOutcomes.java:96-101`) | 1, the generic line |
| `Paused` | the same failed write, through `A/CheckpointApproval.java:75-77` | 1, the generic line |
| `Aborted` | a usage error (`:161-164`) | 2 |
| `Completed` | `reportCompleted`: the cleanup commit lands and "done" is printed (`:154-156`) | 0 |

No outcome reaches the engine. A host `run --resume` ends all four with the internal error of
`A/GitResumeRunner.java:164-167`, before it reads the outcome.

The stable requirement "Total branch-shape classification" of `lifecycle/task-branch-contract`
already answers the second column. Its scenario "Pre-contract tip is a legal initial shape" says
that a record with no outcome and no progress is a run in `Created` that starts the first stage.
Its scenario "An outcome recorded without a state file is Unknown" says that a record with an
outcome and no progress is no run. `D/branch/BranchShapeClassifier.java:165-175` implements both.
So three of the four paths follow the first scenario, and the manual resume on the host does
not. The box take joined the three with task 7.4a of `fix-torn-pair-read`. The second scenario is
followed by `take` alone, which classifies before it loads. Neither path of the manual resume
answers it by the shape, and the box path lands a cleanup commit for a recorded completion.

The creation commit writes both files today (`AG/GitObjectsTaskRepository.java:164-170`). A
record with no progress is therefore a branch an older build wrote or a hand changed. It stays
a legal shape, because the requirement says so. The comment of
`ContainerTipReader.readStateOrInitial` that said a task killed in its first round has only
`task.json` went with that method in `fix-torn-pair-read`.

A third difference is a rule and not a file. A run that recorded an abort is continued by
`take` (`A/TakeLoadedBranchRoutes.java:89`) and refused by the manual resume with a usage error
(`A/GitResumeRunner.java:188-194`, `A/ContainerResumeRunner.java:161-164`). The manual resume
holds two copies of a ladder over the position and the outcome (`A/GitResumeRunner.java:173-195`,
`A/ContainerResumeRunner.java:143-165`), where `take` switches over `TaskRun.runState()`.

### What the earlier changes decided, and what this design keeps

- Design D17 of `model-task-run-aggregate`: a lifecycle write reads the run at the registered
  commit, asks the run and lands the answer over the same commit. No caller computes a state.
  Kept. This design adds no revision that a caller threads through writes.
- Design D18 there: a round and its outcome stay two commits. Kept.
- Design D23 there: a run with no task branch keeps its run in memory behind the same ports.
  Kept.
- An alternative rejected in D17 there: "the engine works on `TaskRun` instead of the context and
  state it passes through a run. Inside one run no outcome is recorded, so the pair is the run;
  the change would touch every engine class for no rule gained." This design reverses that
  rejection. D1 says on which grounds and what the reversal costs.
- Design D3 there, as amended 2026-12-20: `run --resume` of a delivered task whose `Completed`
  commit cannot be read "refuses as `gnomish status <task>` refuses a tip of that shape". That
  is `BranchShapeRefusedException`, the shape report on the console and exit code 7
  (`A/CompletedResume.java:63-67`, `A/RunExitCodeMapper.java:106`). Kept, and D5 follows it for
  every branch whose files read and make no run, and for every branch whose record cannot be
  read.
- Design D1 and D4 of `unify-run-ending`, as revised 2026-12-24: the run ending (`RunEnding`)
  and the park reason (`ParkReason`) are types of `domain.engine`, and an escalation answers
  its own reason through `EscalationReport.parkReason()`. `TakeOutcomeMapper` and
  `TakeExitCodeMapper` are deleted. Kept. This design is written over that result and moves
  none of it.
- Design D2 and D5 of `unify-run-ending`: the exit codes are one enum of `application`
  (`ExitCode`), and the failure classes and their classifier stay in `application`. The table
  of its D5 gives each failure type its code and its line "today" and "after". Kept. D5 of
  this design names a failure type of that table in every row.
- Design D14 to D16 of `own-sandbox-box`, as revised 2026-12-24: a stage round lost to its
  environment is issued once more inside the run, after the runtime answers and the lost box
  is settled. Kept. The engine sees one `execute` and one round, so no round event of D1
  changes. D5 says what it means for the loaded run.
- Group 7 of `fix-torn-pair-read` (tasks 7.1 to 7.6) makes the host lifecycle write read the
  pair first and both files at one registered commit. This design does not touch that write.
- Task 7.4a of `fix-torn-pair-read` (its design D7, "As built at task 7.4a"): a resume gets
  `task.json` and `state.json` as one value, `RecordedTask`, from one reading of the register,
  through `TaskStoreGit.readRecordedTask` on the host and `SandboxRunSupport.readRecordedTask`
  in a box. A record with no progress starts the first stage in a box take too, and a
  `state.json` that the commit carries and git did not give is a refusal. Kept as an answer.
  The loading of D5 gives the same two answers from the parse of the classification, so the
  box read and the rule `RecordedTask.stateOrStart` have no caller left and are deleted (D8).

## Goals / Non-Goals

The goals and non-goals are in `proposal.md`. One design-level boundary is added. This design
changes no commit, no file of the task branch and no order of durable steps. Every decision
below is a change of who decides, or of one answer where there were several.

## Domain model

Required by `.claude/rules/domain-driven-design.md`. The terms are defined in D12.

| Pattern | Here |
|---|---|
| Aggregate | The **task run**, type `TaskRun`. It gains the round events, two factories and two queries. Its parts are unchanged: the task context with its decisions, the progress (`TaskState`), the recorded outcome, the last escalation and the owed mark. |
| Entity | Stage visit and round, as in `model-task-run-aggregate`. Unchanged. |
| Value object | The **loaded task run** (`LoadedRun`): a task run, the **birth facts** (`TaskBirth`) and the denials of interrupted rounds. Two loaded runs with equal parts are equal. `Position` gains two queries. |
| Domain service | `Advancement`, unchanged. |
| Domain event | The existing `EngineEvent` set. A **round event** is a command of the aggregate, named in the past tense because the round has already ended when it is recorded. This change adds no `EngineEvent`. |
| Repository | One adapter with three roles: the **resume opening** loads a task run, `LifecycleEvents.apply` lands a lifecycle event, `AttemptPersistence` lands a round. The roles stay three interfaces (NG3 of the proposal). |

### State table of the task run

Rows 1 to 15 of the state table of `model-task-run-aggregate` stand. This change adds one row,
changes who may fire two rows, and turns one "impossible" pair into a kept invariant.

| # | From | Event | Condition | Action | To |
|---|---|---|---|---|---|
| 0 | a record with no outcome and no progress | loaded | none | none: the run is rebuilt at the start position | at stage (the first) |
| 13 | at stage S | run aborted | none | record the aborted outcome | aborted at S |
| 14 | aborted at S | returned with no reply | none | clear the outcome, the state is kept | at stage S |

Rows 13 and 14 held for `take` alone. They now hold for the manual resume too (D6).

Checks of the rule. Row 0 enters the first state in a second way and adds no state. Every state
has the rows that left it before. Pairs with no row:

- A round event while an outcome is recorded was "impossible" by the order of the callers. It is
  now **forbidden**: the task run refuses it (D1).
- A record with an outcome and no progress, loaded: **forbidden**. No run is built (D5).
- A rebuild from a record that breaks an invariant: **forbidden** (D2).
- The other pairs of the archived table keep their words.

## Decisions

**D1. The round events are methods of the task run, and the progress is changed from nowhere
else.**

*Context:* driven by FR1, FR2, FR21 and G1. It takes up NG2 of `model-task-run-aggregate` for
the engine, and it reverses an alternative that design D17 of that change rejected.

`TaskRun` gains six methods. Each returns the next `TaskRun`, and each first checks that no
outcome is recorded.

| Method of `TaskRun` | Row of the state table | Delegates to (package-private in `TaskState`) |
|---|---|---|
| `roundPassed(AttemptRecord, StageDefinition, PipelineDefinition, ExecutorVersions)` | 2, 3, 4 | `recordPassAndAdvance` |
| `roundFailed(AttemptRecord, ExecutorVersions)` | 5, 6 | `recordQualityFailure` |
| `roundStopped(AttemptRecord, ExecutorVersions)` | 8, 12, and a verdict that is neither a pass nor a failure | `recordUnburnedRound` |
| `roundConsulted(AttemptRecord, ExecutorVersions)` | 7, the asking round | `recordConsultedRound` |
| `pipelineEnded()` | the end of row 3 | `completed` |
| `pendingWork(List<PendingPollRecord>)` | the pending work of the open round | `withPendingPolls` |

A round event on a run whose outcome is recorded throws `IllegalStateException` that names the
event and the outcome. `Engine.run` makes the same check once, before it emits `RunStarted`, so
a run that records an outcome invokes no executor. It is a broken invariant of the caller, not
an answer a caller handles, so it is no `RunChange`. It leaves the engine as a fault, as every
broken invariant of the engine does today (the `requireNonNull` of `Engine.recordedStage`,
`D/engine/Engine.java:141-144`).

The six methods of `TaskState` become package-private. `StateJsonMapper` builds a progress
through the record's canonical constructor and no longer calls `withPendingPolls`.

Package-private is not enough. The five consumers (`StageAttemptLoop`, `DecisionTransition`,
`Engine`, `RoundAsk`, `PendingRound`) share the package `domain.engine` with `TaskState`, so the
compiler lets each of them call a progress method directly. The enforcement is an architecture
spec with its list, `TaskRunEntryBoundarySpec` (task 2.8). It scans the production Java of
every module, comments stripped, for a call of `recordUnburnedRound(`, `recordConsultedRound(`,
`recordQualityFailure(`, `recordPassAndAdvance(` or `withPendingPolls(`, and allows it in
`TaskRun.java` and `TaskState.java` alone. For `completed(` it scans `domain/engine` alone,
because `ExecutionResult` has a method of that name elsewhere. Today that scan has one match,
`D/engine/Engine.java:124`, which moves to `pipelineEnded()`.

*Rationale:* the grounds for reversing the rejection in D17 of `model-task-run-aggregate`. The
owner confirmed this decision on 2026-12-24, after a check in the code.

The steelman of the rejected alternative stands and is not disputed. Inside one run of the
engine the outcome of the task run is always absent, and no round event sets it. So of the six
checks "no outcome is recorded", only the one at the entrance of `Engine.run` can ever fire.
The reversal buys no new rule of the state table beyond that one. The archived decision was a
reasoned decision about scope, and no patch: "inside one run no outcome is recorded, so the
pair is the run; the change would touch every engine class for no rule gained."

The ground of the reversal is maintenance, not a new rule. The owner's two governing goals
are that the code does what its specifications require and that it is easy to maintain. The
evidence, by grep of the production sources on 2026-12-24:

| What was counted | Result |
|---|---|
| Callers of `recordUnburnedRound` | `D/engine/StageAttemptLoop.java`, `D/engine/DecisionTransition.java` |
| Callers of `recordConsultedRound` | `D/engine/DecisionTransition.java` |
| Callers of `recordQualityFailure` and of `recordPassAndAdvance` | `D/engine/StageAttemptLoop.java` |
| Callers of `completed` and of `startOfStage` | `D/engine/Engine.java` |
| Callers of `withPendingPolls` | `D/engine/Engine.java`, `D/engine/RoundAsk.java`, `D/engine/PendingRound.java`, and outside `domain` one file, `AG/state/StateJsonMapper.java` |
| Callers of `TaskState.decided()` | `D/engine/TaskRun.java` alone. The method is package-private already |
| Production files that name `TaskState` | 123: 60 of `application`, 25 of `adapters/git`, 31 of `domain`, 5 of `bootstrap`, 2 of `adapters` |
| Types that pair a context with a progress | 8, listed in "Context" |

So the six methods that record a round, end the pipeline or open a view are called from three
files, all of `domain.engine`. Outside `domain` the progress is written from one file, the
state mapper. A first count named `decided()` as written from `adapters/git` and from
`application`. It is not: the matches there are the accessor `DecisionCapReached.decided()`
(`AG/state/SpentCapMapper.java:48`, `A/DecisionNeededRender.java:71`).

What the reversal gains, as the owner gave it:

1. The eight twin types go. A reader no longer asks which of two forms of one progress a
   type holds.
2. One value passes through the layers. The 85 files of `application` and `adapters/git`
   that name the progress meet it as a part of the task run, or not at all.
3. A new rule of the run lands in one place. The transitions by signal of
   `add-signal-transitions` are the next such rule.

The check at the entrance of the engine comes with it. "No round is recorded while an outcome
is recorded" was kept by each route clearing the outcome before it started the engine (FR7 of
`make-checkpoint-gate-durable`). Six sequences start the engine, and the engine could not
check, because it never saw the outcome. Task 1.6 measures that all six keep the rule today.

The pickup condition of NG2 of `model-task-run-aggregate`, "an engine step that must read the
recorded outcome", is not met by any change. `add-signal-transitions` states no rule over a
round and an outcome together: its transition counts are in `TaskState` (its design D6), and
`Advancement` chooses the position for the transitions of `TaskState` (its design D16). The
deferral is taken up ahead of its condition, on the ground above.

What is lost by the reversal. Every class of `domain.engine` that passes the pair is edited,
eight pair types are removed, the plugin API breaks (D11), and hundreds of places in the specs
that build an outcome or call the engine are moved. The price is mostly mechanical: changed
signatures. The archived decision avoided all of that.

*Alternatives rejected:* (0) No mechanism: leave the engine on the pair, as D17 of
`model-task-run-aggregate` decided. Nothing breaks today. The progress keeps two writers, and
the rule at the entrance of the engine stays a convention of six callers. (1) One sealed
`RoundEvent` type and one method `record(RoundEvent)`, symmetric with `handle`. It is the
strongest alternative, because one method is one place to gate. It is rejected because a
second command type beside `RunCommand` invites a writer to switch over it, as the lifecycle
write switches over `RunCommand` today (register entry O1), and a round event has no answer
but the next run. (2) New variants of `RunCommand`. A round is never landed by the lifecycle
write, so `LifecycleWrite.eventOf` would need arms that cannot happen. (3) Return `RunChange`
from a round event. Its `Refused` arm would have to be handled at every call site for a case
that is a defect. (4) A narrower type: the engine classes receive an interface of `TaskState`
with no recording method. Every reader of the progress in the engine would change its type for
a ban the scan gives with one spec. (5) Move `TaskState` into a package of its own, so that
package-private closes the door by the compiler. It is the stronger enforcement. It is
rejected for this change because `TaskState` is named by 123 production files and by the
plugin API, and the move is a rename of that size with no behaviour. Pickup: the change that
next moves a type of `domain.engine`.

**D2. A task run is started or rebuilt, and a rebuild checks two invariants.**

*Context:* driven by FR3, FR18 and G2.

The constructor of `TaskRun` becomes private. Three static factories replace it:

- `TaskRun.started(TaskContext, PipelineDefinition)` and
  `TaskRun.started(TaskContext, PipelineDefinition, String fromStage)`: row 1.
- `TaskRun.recorded(TaskContext, TaskState, @Nullable RecordedOutcome, @Nullable EscalationReport,
  boolean owed)`: the rebuild. It throws `RunRecordFault`, an `IllegalArgumentException` of
  `domain.engine` with a sentence that names the broken rule, when:
  1. the outcome is `Escalated` and the last escalation is null;
  2. the owed mark is set and the outcome is null or `Aborted`.
- `TaskRun.recordedWithoutProgress(TaskContext, @Nullable EscalationReport, PipelineDefinition)`:
  row 0. It answers the run that `started` answers, with the last escalation carried.

Both invariants hold for every run `handle` can produce: `end` sets the last escalation of an
escalated outcome and never owes an abort, and every other event clears the mark together with
the outcome (`D/engine/TaskRun.java:217-227`). Task 2.1 proves that with a property spec before
the constructor is closed. If the property fails for a reachable run, the invariant is wrong and
the task stops.

`TaskRecord.run(TaskState)` is renamed `TaskRecord.rebuild(TaskState)` and calls `recorded`. The
new name can be scanned for, which `.run(` cannot. The factory `recorded` is bounded by a list
that `TaskRunEntryBoundarySpec` holds (task 2.8, FR21):

| Call | Allowed in | Why |
|---|---|---|
| `TaskRun.recorded(` | `A/port/git/TaskRecord.java`, `AD/engine/InMemoryLifecycleEvents.java` | the document of a branch, and the run a branchless run keeps in memory (D23 of `model-task-run-aggregate`) |
| `TaskRun.recordedWithoutProgress(` | `AG/TaskRunLoad.java` | row 0 of the state table |
| `.rebuild(` | `AG/LifecycleWrite.java`, `AG/BranchTipFactsReader.java`, `AG/BranchStateReader.java`, `AG/DeliveredBranchReader.java`, `A/TakeFreshClaim.java` | the four readers of a branch, and the fresh claim that reads back the record it just wrote (NG1) |

No other class of `application` or `bootstrap` rebuilds a run. A class that needs one receives
it: from the opening, from the engine's outcome or from the delivered record (D3).

`BranchTipFactsReader.factsFrom` builds the run
inside the guard of the task file (`AG/BranchTipFactsReader.java:98-104`), where today it builds
it after both guards (`:118`). A `RunRecordFault` therefore becomes
`EnvelopeStatus.Unreadable` of `task.json` with the fault's sentence, the classifier answers
`Corrupt`, and the classification still never throws.
`BranchStateReader.requireLastEscalation` is deleted.

*Alternatives rejected:* (0) No check: keep the public constructor. The reader's second check
stays, and the next reader forgets it. (1) Check equality of the escalated outcome's report and
the last escalation. The two are written by two mappers, and a difference in how they round-trip
would turn sound branches into `Corrupt`. Presence is what the reader needs. (2) A third
invariant, "a completed outcome stands at the pipeline end". It is true by reading, and nothing
needs it. An invariant with no reader is a way to refuse a branch for nothing.

**D3. The engine works on the task run, and the eight pairs are removed.**

*Context:* driven by FR4, FR5 and G3.

- `Engine.run(PipelineDefinition, TaskRun, Workspace, EnginePorts)`.
- `TaskOutcome` carries `TaskRun run` in each of its four records, where it carries a progress
  and a context. `finalState()` and `finalContext()` stay as methods of the interface that read
  the run, so the 41 call sites that read them do not change. The run of an outcome the engine
  answers records no outcome. The run of an outcome that `application` builds from a branch is
  the loaded run, which may record one.
- `StageResult.Passed(TaskRun)`, `DecisionTransition.Next.Answered(TaskRun)`,
  `EnginePreflight.Admission.Admitted(TaskRun, StageDefinition)`.
- `A/port/git/DeliveredBranchState.java` is deleted. `DeliveredRecord.Read` carries a `TaskRun`
  that `AG/DeliveredBranchReader.java:122` rebuilds from the `Completed` commit. Its readers are
  `A/CompletedResume.java:58-62`, `A/TakeReconcileFinish.java:77-79`,
  `A/GitResumeRunner.java:122` and `A/ContainerResumeRunner.java:125`.
- `AdHocTaskSynthesizer.SynthesizedTask` and `TrackerTaskSynthesizer.SynthesizedTrackerTask` are
  deleted. Both synthesizers return `TaskRun.started(...)`.
- `RunnerOutcomeLoop.Resumption` is deleted. `EscalationResume.resume` returns the applied
  `TaskRun`.
- `TaskRun` gains two queries. `currentVisit()` answers the progress in its start-of-stage form
  with the pending entries of the open round kept, which is what `Engine.resumedFrom` answers
  today. `nextRoundNumber()` answers the size of that view's round list. `Engine.resumedFrom`
  moves into `TaskRun` as a private method. The engine classes hold one `TaskRun` and ask it.

`AttemptPersistence.persist(String taskId, TaskState state, ToolTrace trace)` and
`persistPending` keep their signatures. The engine hands them `run.state()` (NG3).

Ten places of `application` build a `TaskOutcome` today, each from a progress and a context.
After this decision each takes a run it was given, and none assembles one:

| Site | Outcome | Source of the run |
|---|---|---|
| `A/TakeLoadedBranchRoutes.java:186` | `Paused`, the park a gate is owed | the opened run (`OpenedRun.loaded().run()`, D7) |
| `A/TakeReconcile.java:121` | `Paused`, a recovered park | the opened run |
| `A/TakeReconcile.java:128` | `Escalated`, a recovered park | the opened run |
| `A/TakeReconcileFinish.java:118` | `Completed`, an uncleaned completion | the opened run |
| `A/TakeReconcileFinish.java:86` | `Completed`, a delivered task | the run of `DeliveredRecord.Read` |
| `A/GitResumeContinuation.java:107` | `Escalated`, the manual resume of an escalation | the opened run |
| `A/ContainerResumeOutcomes.java:96` | `Escalated`, the same in a box | the opened run |
| `A/GitModeRunner.java:161` | `Completed`, after the engine | the run of the engine's outcome |
| `A/GitResumeContinuation.java:182` | `Completed`, after the engine | the run of the engine's outcome |
| `A/ContainerTerminalDrive.java:116` | `Completed`, after the engine | the run of the engine's outcome |

The last three read the progress from the branch a second time today and build the `Completed`
outcome from that read and from the context the engine answered. NG1 keeps that read. After
this decision the read stays where it is and stays required: an absent progress still ends
with `AbsentEnvelope.state`, and a read that fails still fails. Its answer no longer feeds the
outcome, which is the engine's. `take` already records the engine's outcome with no second read
(`A/TakeEngineExecution.java:171`, `A/TakeContainerEngineExecution.java:191`).

What is lost: at these three sites the progress the done report prints comes from memory, where
it came from the branch. The two are equal when the last round commit landed what the engine
holds. Task 3.5 proves that equality on real repositories for both media before the three
sites change. If it fails, the task stops, and the port gives the run whole instead (the
alternative 3 below), through `/opsx:update`. The follow-up of NG1 removes the read or makes it
the source again, as its drive service decides.

*Rationale:* a caller that holds two forms of one progress must pick, and seven callers pick
today. A query has one answer.

*Alternatives rejected:* (0) No mechanism: keep the pairs and change only the entrance. The
engine would then unpack the run at every step, and the pairs would be built from a run and
turned back into one. (1) Remove `finalState()` and `finalContext()` and make every reader ask
`run()`. That is 42 edits that change no behaviour, and the two methods are reads.
(2) Change `AttemptPersistence` to take the run. Eight implementations and the spec doubles
change, and the round commit still lands the progress file alone. (3) For the three sites of
the second read, a port method that answers the run whole at the registered commit. It keeps
the branch as the source. It is rejected because it adds a method to `TaskStoreGit` and to
`SandboxRunSupport` that NG1 then removes, and it changes the source of the context from the
engine's answer to the branch, which is a change of the same size in the other half of the
pair. (4) Let the three sites call `TaskRun.recorded(context, state, null, null, false)`. It is
the shortest edit, and it is the assembly from five values that G2 removes.

**D4. The creation of a task takes the started run.**

*Context:* driven by FR4.

`TaskRepository.createTask` today, after `unify-run-ending` (its design D8):
`TaskCreation createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState
initialState)`. After: `TaskCreation createTask(TaskRun started, ObjectId lawCommit, BasePin
pin)`. Its implementations are `AG/GitTaskRepository.java:120`,
`AG/GitObjectsTaskRepository.java:142`, `AG/PushBestEffortTaskLifecycleStore.java:70` and
`AG/PushBestEffortTaskRepository.java:75`. Its application callers go through
`A/GitFreshTaskSupport.java:68-76`, called at `A/TakeFreshClaim.java:106`,
`A/TakeContainerFreshClaim.java:97`, `A/GitModeRunner.java:120` and
`A/ContainerGitModeRunner.java:77`. A started run that records an outcome is refused by the
repository with `IllegalArgumentException`.

*Alternative rejected:* (0) Keep the two parameters. It is the last port method that takes a
context and a progress side by side.

**D5. One loading, with one answer for each absent file.**

*Context:* driven by FR6, FR7, FR8, FR9, FR19, FR20, FR22, NFR-R2, NFR-R3 and NFR-P1.

A new class `AG/TaskRunLoad.java` turns the facts of one registered commit into one answer. It
is the only code that decides what an absent file means for a resume. It takes the result of the
one parse, `BranchTipFactsReader.factsFrom`, extended to hand back the `TaskRecord` it parsed
beside the facts, the shape the classifier gives those facts, and the pipeline definition.

| What the registered commit carries | Shape (unchanged) | Answer of the loading |
|---|---|---|
| a record and a progress that rebuild | `Run(state)` | `Opened` with the loaded run |
| a record with no outcome, no progress | `Run(Created)` | `Opened` with `TaskRun.recordedWithoutProgress` |
| a record with an outcome, no progress | `Unknown` | `NotARun(shape)` |
| no record, the cleanup commit registered | `Delivered` | `Delivered` |
| no record, anything else | `Bare`, `Unregistered`, `Unknown` or `Corrupt`, by the classifier | `NotARun(shape)` |
| a file that does not parse, an unsupported version, a refused rebuild | `Corrupt` or `UnsupportedVersion` | `NotARun(shape)` |
| a foreign range | `ForeignRange` | `NotARun(shape)` |
| a read that git did not answer | none: the read throws | the throw, with git's words (FR5 of `answer-git-questions-once`) |

Under a claim a caller turns `NotARun(shape)` into `BranchQuarantineException(taskId, shape)`,
whatever the shape is. That is the quarantine park (`A/ClaimedRunFailureDispatch.java:136`,
class `QUARANTINE` of `unify-run-ending`), as `take` answers these shapes today from its
classification.

A manual resume holds no claim and has an exit code to give. The governing rule of this series
of changes is that a change does not alter which exit code a failure gets, except where its
proposal declares the alteration by name with its reason. So the manual resume answers
`NotARun(shape)` by the kind of the branch, through one new class `A/ManualResumeRefusal.java`,
which holds one switch over the shape with no `default`. The columns "today" and "after" use
the words of design D5 of `unify-run-ending`: "own" is the failure's own message with no stack
trace, "reported" is no line because the command printed its report, "generic" is the line
`gnomish run failed: …` with the stack trace in the log.

| Kind of branch | Answer of the opening | Failure type after | Today: code, line | After: code, line |
|---|---|---|---|---|
| a foreign range | `NotARun(ForeignRange)` | `BranchQuarantineException` | 9, own (`A/branch/ForeignRangeGate.java`) | equal |
| a state file of an unsupported version | `NotARun(UnsupportedVersion)` | `BranchShapeRefusedException`, after the shape report | 1, own: `UnsupportedStateFileVersionException` (`A/RunExceptionReporting.java:61`) | 7, reported. Situation 8 |
| a state file that does not parse | `NotARun(Corrupt)` | `BranchShapeRefusedException`, after the shape report | 1, generic: `MalformedStateFileException` or `UnparsedStateFileException` reaches the `default` arm of `A/RunExitCodeMapper.java:120` | 7, reported. Situation 8 |
| a `task.json` that parses and breaks an invariant of the task run (D2) | `NotARun(Corrupt)` | `BranchShapeRefusedException`, after the shape report | an escalation with no last escalation: 1, own (`InternalErrorException`, `A/GitResumeContinuation.java:103-105`, `A/ContainerResumeOutcomes.java:92-94`). An owed mark with no park: the run continues | 7, reported. Situation 7 |
| a record with an outcome and no progress | `NotARun(Unknown)` | `BranchShapeRefusedException`, after the shape report | host: 1, own (`InternalErrorException`). Box: 1, 2 or 0 by the outcome (the table of "Context") | 7, reported. Situations 3a to 3d |
| no record on a tip that is not delivered | `NotARun(Unknown)`, `NotARun(Bare)` or `NotARun(Unregistered)` | `BranchShapeRefusedException`, after the shape report | host: 1, own (`AbsentEnvelope.task`). Box: 1, generic (an uncaught `MissingObjectException`) | 7, reported. Situation 5 |
| a register that is no ancestor of the tip, or a tip with files and no register | `NotARun(Unknown)`, `NotARun(Unregistered)` | `BranchShapeRefusedException`, after the shape report | not read in the code. Task 1.8 measures it | 7, reported, when task 1.8 shows a failure today. A shape that resumes today stops the task |
| a delivered task whose `Completed` commit cannot be read | `Delivered`, then `DeliveredRecord.Unreadable` | `BranchShapeRefusedException`, after the shape report | 7, reported (`A/CompletedResume.java:63-67`, D3 of `model-task-run-aggregate` as amended 2026-12-20) | equal |
| a branch that exists nowhere | `Nowhere` | `UsageException` | 2, own | equal. The box sentence becomes the host's (situation 6) |
| a local branch and origin that diverged | none: the opening throws | `DivergedBranchException` | 5, generic | equal |

So the switch of `ManualResumeRefusal` has two answers. A foreign range throws
`BranchQuarantineException`. Every other shape prints the shape report and throws
`BranchShapeRefusedException`. The switch still names each shape and has no `default`, so a
shape added later does not compile until it is given an answer.

Each row names a failure type of design D5 of `unify-run-ending`, with the code and the line
that table gives the type: `BranchQuarantineException` 9 own, `BranchShapeRefusedException` 7
reported, `UsageException` 2 own and `DivergedBranchException` 5 generic. No failure type
changes its code. This design adds no failure type, so the enum of D2 there needs no new
row. `UnsupportedStateFileVersionException` keeps 1 own in that table and is still thrown by
`gnomish usage` (NG13 of the proposal). A manual resume no longer ends with it.

The same record under the three readers that share the classification, today and after:

| A record that cannot be read | `gnomish status` | `run --resume`, undelivered branch | `run --resume`, behind a delivered tip |
|---|---|---|---|
| an unsupported version, today | 7 (`A/StatusCommand.java:142-144`) | 1, own | 7 |
| a file that does not parse, today | 7 | 1, generic | 7 |
| an escalation with no last escalation, today | 1, an uncaught `IllegalStateException` (`AG/BranchStateReader.java:181-188`) | 1, own | does not arise: a `Completed` commit records a completion |
| each of the three, after | 7 | 7 | 7, where it arises |

The alterations this table declares are two, and the owner accepted both.

1. A branch whose files read and make no run exits 7 in a manual resume, where it exited 1 as
   an internal error, and in a box 1, 2 or 0 (accepted 2026-12-23). Its reason is that exit
   code 1 there is the defect this change removes, and the answer a manual resume gives to a
   branch it cannot continue is already decided: D3 of `model-task-run-aggregate` as amended
   2026-12-20 says it refuses "as `gnomish status <task>` refuses a tip of that shape".
2. A task record that cannot be read exits 7 in a manual resume of an undelivered branch,
   where it exited 1 (decided 2026-12-24). Its reason is that one fault had two codes by
   where it was met: the same file exits 7 behind a delivered tip since 2026-12-20, and
   `gnomish status` exits 7 for it. A script that tested 1 for these branches tests 7 after
   this change, and the release notes say so (UX4).

`ManualResumeRefusal` prints the report and throws through the one helper that
`A/CompletedResume.java:63-67` uses today, which moves into it. Exit code 9 keeps one meaning,
the foreign range. No row answers 7 for one branch and 9 for another of the same kind, and no
row answers 1.

The stable scenario "Each tool failure has its exit code below 10" of `cli/manual-run` names
code 7 as "a branch shape `status` refuses to inspect (a quarantine shape)". A `Bare` branch is
no quarantine shape, and `status` prints it calmly. So the delta modifies that scenario
explicitly: code 7 is also "a branch a `run --resume` cannot read as a run". Those words hold
a record that cannot be read too, so the second alteration needs no further edit of the
list. The block is layered on the block of `unify-run-ending` for the same requirement. The
stable scenario "Unknown version refuses resume" of `git/git-task-persistence` asks for "an
error naming the file and the unsupported version". The shape report of `UnsupportedVersion`
names both, so the scenario stays true and is not modified.

The loaded task run is `A/port/git/LoadedRun.java`: `TaskRun run`, `TaskBirth birth`
(`String baseCommit`, `Instant createdAt`, `BasePin pin`) and `List<Denial>
interruptedRoundDenials`. It holds no commit id. The position on the branch stays inside the
adapter: a lifecycle write reads the registered commit again and decides there (D17 of
`model-task-run-aggregate`), so a caller has no use for the commit it loaded from.

The loaded run is what the branch recorded when it was opened. Two steps write to the branch
after that, and both exist apart from this change: the settlement of a kept box at the start
of a box continuation (`ContainerResumePreparation.prepare`), and, after `own-sandbox-box`
(its D16), the settlement of a box whose round was lost inside the run. Each lands a salvage
commit and records denials of the interrupted round, merged by identity at the registered
commit. Neither changes the progress or the outcome, so the task run of the loaded run stays
true. The list `interruptedRoundDenials` of the loaded run is the list at the opening. A
reader that needs the list after a settlement reads the branch, as `status` does. No class
writes the loaded list back.

A round that `own-sandbox-box` ends without a record agrees with the loading. When the
runtime stays down, the run ends on the operator's precondition and nothing is recorded (its
D15). The next pickup loads the same progress, so `nextRoundNumber()` answers the number of
the lost round. When the repeat fails too, the task is parked as an escalation, and the next
opening loads a run in `Parked`.

The four answers of today, each kept as a rule or removed:

| Today's answer | Fate |
|---|---|
| `take` on the host starts the pipeline | Kept. It is the rule, now of the loading. |
| A manual resume in a box starts the pipeline for a record with no outcome | Kept. |
| A manual resume in a box answers a record with an outcome by that outcome: a failed write, a usage error, or a cleanup commit with exit 0 | Removed. The stable scenario says the branch is no run, so nothing is written. Exit 7 (the table above). |
| A manual resume on the host throws an internal error | Removed. |
| A manual resume ends with exit 1 for a record it cannot read | Removed. Exit 7 with the shape report, as `status` answers and as the delivered tip answers. |
| `take` in a box threw `MissingObjectException` | Removed already, by task 7.4a of `fix-torn-pair-read`. The box take starts the pipeline, and the loading keeps that answer. |
| The crash and quarantine reports read the progress and take any failure as "nothing to name" (`A/take/RecordedStateRead.java:47-58`) | Kept as an explicit rule of that report: it decides nothing and names no stage. It is on the list of D14. |

*Rationale:* the classification and the resume already share one parse since
`model-task-run-aggregate` (its goal G8). What was missing is that the resume used it. With the
loading built on that parse, NFR-R3 holds by construction, and `LoadedRunIdentitySpec` proves it
on real branches.

*Alternatives rejected:* (0) No mechanism: correct the two failing paths in place. The four
readers stay, and the fifth path copies one of them. (1) The port answers the record and an
optional progress, and each caller builds the start run. Four callers then hold the rule. (2)
The loaded run carries the commit it was read at, and a write takes it as the expected value.
It is the strongest alternative, because it is what "loaded and saved whole" usually means. It
is rejected for the reason D17 of the archived change gave, which still holds: one pickup makes
several writes of its own between a load and a write, so every caller would thread a revision
through them, while a write that decides at the registered commit needs none. (3) Refuse a
record with no progress on every path, since no current build writes one. The stable scenario
"Pre-contract tip is a legal initial shape" promises the start, and a scenario cannot be
dropped through a `MODIFIED` block. (4) Exit code 9 for every `NotARun` in a manual resume,
which the first form of this decision chose. One command would then answer 7 for a delivered
task with an unreadable record and 9 for an undelivered one, and code 9 would gain a second
meaning that the stable list does not name. (5) Keep exit code 1 for a state file of an
unsupported version and for one that cannot be read, which the second form of this decision
chose. It alters no code that a script may test today, and the rule of the series asks for a
reason beyond tidiness. The owner rejected it on
2026-12-24. One fault would keep two codes by where it is met, and `status` and a manual
resume would keep two answers for one branch. (6) Keep exit code 1 for every `NotARun` but
the foreign range. No code changes. It is rejected because the report of an internal error is
what the operator gets today, and the shape report with the code of `status` is the answer
the archived decision already chose for the manual path. (7) Give `gnomish usage` code 7 for
the same record in this change. `usage` walks the history and classifies no shape, so the
change would be a second reader of the classification with its own report. NG13 of the
proposal defers it.

**D6. The manual resume routes by the run state, and it continues an aborted run.**

*Context:* driven by FR10, FR14 and U1.

A new class `A/ManualResumeRoute.java` holds the one switch of the manual resume, over
`TaskRun.runState()`, with no `default`. It calls a small interface `ManualContinuation`, which
`GitResumeContinuation` implements for the host and a new `ContainerManualContinuation` over
`ContainerResumeOutcomes` implements for a box.

| Run state | Arm | Today |
|---|---|---|
| `AwaitingApproval` | `resumePaused` | the same, by the position test |
| `Created`, `InProgress`, `Answered` | `resumeFromRecordedPosition` | the same, by the null outcome |
| `CompletedUncleaned` | `reportCompleted` | the same |
| `Parked`, outcome `Escalated` | `resumeEscalated` | the same |
| `Parked`, outcome `Paused` at no gate | `resumePaused` | the same |
| `Aborted` | `resumeReturned`: apply `ReturnWithoutReply`, then continue from the recorded position | a usage error, exit 2 |

The route is reached for `Opened` alone. `Delivered` prints the done report, `Nowhere` is the
usage error, and `NotARun` goes to `ManualResumeRefusal` (D5).

`resumeReturned` is one new method of each continuation. The box form starts its continuation
with `ContainerResumePreparation.prepare` after the write, as D20 of `model-task-run-aggregate`
requires of every continuation that follows a lifecycle write.

`ResumeDecisionGuard.requireEscalatedFor` takes the `TaskRun` and keeps its sentences. It stays
the exemption that D12 of `model-task-run-aggregate` lists, and `ResumeDecisionGuardRuleSpec`
keeps proving that it refuses exactly where `ReturnWithReply` is refused.

*Rationale for the abort:* the owner accepted this on 2026-12-23. An aborted run is a run
whose last pickup ended in a crash or in a failed write, the classes `CRASH` and `PERSISTENCE`
of `unify-run-ending`. A round lost to a docker outage is no abort: `own-sandbox-box` repeats
it, parks the task or releases the claim with nothing recorded (its D14 and D15). `take`
continues an aborted run with no human, after a backoff and under the fuse. A
person who types `run --resume` has decided to continue. Refusing that person what the daemon
does alone protects nothing, and the refusal's advice, "start a new task", throws away the
recorded rounds. The rule is already in the task run (row 14), so the manual path needs no rule
of its own.

The reason the code gives for today's refusal no longer holds. The comment at
`A/GitResumeRunner.java:188-190` says an abort means that the durability guarantee of an
earlier visit broke, so the state may be inconsistent. Since then the abort commit carries
both files of the registered commit, "so a later pickup resumes from the factory's record"
(the requirement text of `git/git-task-persistence`), and `take` continues such a branch
(`A/TakeLoadedBranchRoutes.java:89`). No stable requirement asks for the refusal: "Resume
invocation" of `cli/manual-run` has no scenario about an aborted run. One difference stays:
the manual path has no backoff and no fuse, and a person decides each retry.

*Alternatives rejected:* (0) Keep the two ladders. A run state added later compiles and is
routed by neither. (1) Keep the refusal as a stated rule of the manual path. It is the
strongest alternative, because it changes nothing an operator knows. The owner decided
against it on 2026-12-23: the two commands would keep two answers for one branch, which is
what this change exists to end. (2) A "next step" type in `domain`
that both commands switch over. `RunState` is that type already. The arms differ by command on
purpose: a gate whose park was lost is approved by `run` and parked by `take`, and both have
scenarios.

**D7. One opened run replaces the two resume bundles, and the routes take it with the order.**

*Context:* driven by FR13. It takes up register entry O2.

`A/OpenedRun.java` is `record OpenedRun<M>(LoadedRun loaded, LocalTaskBranch branch, M medium)`.
`M` is `HostWorkplace(Path root)` for the host and `SandboxRunSupport` for a box.
`ResumeMechanics<B extends ResumedBranch>` becomes `ResumeMechanics<M>`.

| Method of `ResumeMechanics` today | After |
|---|---|
| `B loadBranch(Path, String)`, null for delivered | `ResumeOpening<M> open(TakeOrder)` |
| no method: a route asks `branch.recorded().stateOrStart(definition)` (`A/TakeLoadedBranchRoutes.java:72`), which replaced `TaskState readFinalState(B)` in `fix-torn-pair-read` | that call goes: the opened run holds the run |
| `confirmTerminalWrite(Path, B)`, `deliveredCleanup(B)` | the same, over `OpenedRun<M>` |
| `resumeWithoutDecision(TakeOrder, B, TaskState)` | `resumeWithoutDecision(TakeOrder, OpenedRun<M>)` |
| `recordPark(TakeOrder, B, TaskOutcome.Paused)` | the same, over `OpenedRun<M>` |
| `TaskState approveCheckpoint(TakeOrder, B)` | `OpenedRun<M> approveCheckpoint(TakeOrder, OpenedRun<M>)`, the applied run in the same opened run |
| `RunChange resumeFrom(TakeOrder, B)` | the same, over `OpenedRun<M>` |
| `RunChange appendDecision(Path, B, TaskState, String)` | `appendDecision(OpenedRun<M>, String)` |
| `resumeDecided(TakeOrder, B, TaskContext, TaskState)` | `resumeDecided(TakeOrder, OpenedRun<M>)`, the opened run holding the applied run |

The eight signatures of register entry O2 lose the progress parameter:
`TakeLoadedBranchRoutes` (`deliverOwedPark`, `finishUncleaned`, `resumeParked`, `resumeAtGate`),
`TakeDecisionResume` (`resume`, `resumeReturned`, `ackAndResume`) and
`ResumeMechanics.resumeWithoutDecision`. `TakeDecisionResume` keeps the retry component that
`unify-run-ending` gave it.

Two rules that sat beside the switch move into the task run as queries, because they read only
its parts: `TaskRun.parkOwed()` replaces `TakeLoadedBranchRoutes.isOrphanedPark` (`:201-205`),
and `TaskRun.pausedAtGate()` replaces the test at `:182`. `isEscalationDecision` (`:215-219`)
stays in `TakeLoadedBranchRoutes`. It asks the escalation for its park reason through
`EscalationReport.parkReason()`, whose owner is in `domain` after D4 of `unify-run-ending`.
The rule it holds is another one: `take` reads a reply only for a park with the reason
`ESCALATION`. That is the rule of the tracker protocol, which `run` does not share, and D4 of
`unify-run-ending` leaves it in `application`. It takes the `TaskRun` in place of the two
values.

The fresh claim builds the same value: `A/TakeFreshClaim.java:115-121` builds an
`OpenedRun<HostWorkplace>` from the record it reads back, through `TaskRecord.rebuild` over the
progress of the started run, where it hands the `RecordedTask` it read back to a
`ResumeBootstrap` today. It is
on the list of D2.

Deleted types, with their duties and carriers:

| Deleted | Callers today | Duty | Carrier |
|---|---|---|---|
| `A/ResumedBranch.java` | implemented by the two bundles; taken by `A/AnsweredTipRedrive.java:41`, `A/TakeReconcile.java:110`, `A/TakeReconcileFinish.java:117`, `A/TakeLoadedBranchRoutes.java:201`; the bound of `A/ResumeMechanics.java`, `A/TakeDispositionResume.java`, `A/TakeWorkRouter.java:92`, `:101` | the shared accessors over `recorded()`, `branchName()`, `run(TaskState)` | `OpenedRun`: the accessors read `loaded().run()`, `branchName()` moves to it, `run(TaskState)` has no subject left |
| `A/ResumeBootstrap.java` | built at `A/TakeResumeBootstrap.java:107` and `A/TakeFreshClaim.java:117-121`; taken by `A/TakeEngineExecution.java:120`, `A/GitResumeContinuation.java:48`, `A/HostResumeMechanics.java`, `A/TakeResumeRunner.java`, `A/GitResumeRunner.java` | the host bundle: the `RecordedTask` (the record, which holds the base commit and the pin for the law rebind, and the progress), the worktree path and the branch | `OpenedRun<HostWorkplace>`; the base commit and the pin are in `TaskBirth` |
| `A/ContainerResumeBootstrap.java` | built at `A/TakeContainerResumeBootstrap.java:88`; taken by `A/ContainerResumeMechanics.java`, `A/TakeContainerResumeRunner.java` | the box bundle: the same `RecordedTask`, the branch and the run support | `OpenedRun<SandboxRunSupport>` |

*Alternatives rejected:* (0) Keep the bundles and add the run to each. The state would still
travel beside them, and the pair of bundles stays a declared pair. (1) Introduce the port of
the execution medium now and make `M` that port. It is where this goes (NG1), and it is the
larger half of the planned change. The type parameter is the seam: the follow-up replaces `M`
and touches no route.

**D8. One operation opens a branch for a resume, and the order of its steps is the adapter's.**

*Context:* driven by FR11, FR12, NFR-R1, NFR-R4, NFR-O2, G5 and U5.

`TaskBranchGit` gains two methods, and `GitTaskBranches` implements them through one new class
`AG/ResumeOpener.java`:

- `ResumeOpening<HostWorkplace> openInWorktree(RegisteredClone clone, String taskId,
  PipelineDefinition definition)`
- `ResumeOpening<CloneWorkplace> openInClone(Path cloneDir, String taskId, PipelineDefinition
  definition)`

`ResumeOpening<W>` is a sealed type of `A/port/git` with four members: `Opened(LoadedRun loaded,
LocalTaskBranch branch, W workplace)`, `Delivered()`, `NotARun(BranchShape shape)` and
`Nowhere()`. `CloneWorkplace` has no component: a box route turns it into its
`SandboxRunSupport` after the opening.

The one order, with what each step is today:

| # | Step | Host today (`A/TakeResumeBootstrap.java`) | Box today (`A/TakeContainerResumeBootstrap.java`, `A/ContainerResumeRunner.java`) |
|---|---|---|---|
| 1 | require the ref format | `:77` | `:60`, `:106` |
| 2 | locate the branch, with the touchpoint fetch | `:85` | inside `ensureLocalTaskBranch` (`:62`, `:108`) |
| 3 | adopt it; nowhere answers `Nowhere` | `:86-90` | the same call |
| 4 | materialize the worktree, in a worktree opening only | `:93` | none |
| 5 | reconcile local with what origin delivered | `:94`, in the worktree | the same call as step 2 |
| 6 | classify at the local branch and parse once | `:97` | `:68`, `:116` |
| 7 | a foreign range answers `NotARun` with no push | `:97` | `:68`, `:116` |
| 8 | bring origin up to the local tip, best-effort, touchpoint `resume-start` | `:101` | `:72`, `:120` |
| 9 | answer by D5, from the parse of step 6 | `:105`, one read of both files (`readRecordedTask`) | `:77`, `:135-139`, the same read in a box |

No step is added, removed or moved for either medium, so the kill-point matrix does not change
(NFR-R1). Step 6 classifies at the local branch that step 3 answered and runs no further locate,
which is what `classifyShape(cloneDir, taskId)` does today for a branch that is local.

Three duties that the deleted classes carry without naming them, and their carriers:

- **The remote-outage signal.** `A/serve/RemoteOutageSignalingTaskBranchGit.java:61-82` wraps
  `ensureLocalTaskBranch`, `adopt` and `locate`, and opens the daemon's condition when origin
  cannot be asked. The opener calls the locator inside the adapter, below that decorator. So the
  decorator wraps the two new methods in `signalingOutage`, and the opener throws
  `BranchLocationUnavailableException` for an unavailable location, as `adopt` does today.
  `RemoteOutageOpeningSpec` proves the condition opens once.
- **The task id in the log context.** Each bootstrap sets the MDC key from the record
  (`A/TakeResumeBootstrap.java:106`, `A/TakeContainerResumeBootstrap.java:87`,
  `A/ContainerResumeRunner.java:138`). A new `A/ResumeEntry.java` is the only application caller
  of the two port methods. It sets the key for `Opened` and returns the opening.
- **The gate before the push.** `A/branch/ForeignRangeGate.java` is deleted. Its callers are
  the three sites above. Its duty, "classify after the reconcile and refuse a foreign range
  before any push", is steps 6 and 7. `ForeignRangeGateBoundarySpec` is rewritten to assert that
  the literal `resume-start` appears in `ResumeOpener` alone and after the classification.

Deleted classes: `A/TakeResumeBootstrap.java` (callers `A/TakeResumeRunner.java:88`,
`A/GitResumeRunner.java:83`, `:150`), `A/TakeContainerResumeBootstrap.java` (caller
`A/TakeContainerResumeRunner.java:62`) and lines `:106-139` of `A/ContainerResumeRunner.java`.
`SandboxRunSupport.readRecordedTask` (`A/port/run/SandboxRunSupport.java:194`), with
`B/ContainerRunSupport.java:188-191` and `B/ContainerTipReader.java:91-123` (the method and its
private `stateOf`), is deleted: its callers were the two box sequences
(`A/TakeContainerResumeBootstrap.java:77`, `A/ContainerResumeRunner.java:135`). Task 7.4a of
`fix-torn-pair-read` put that one method in place of `readTaskJson` and `readStateOrInitial`,
which this design named before. `RecordedTask.stateOrStart` (`A/port/git/RecordedTask.java:28-30`)
is deleted with its four callers (`A/TakeLoadedBranchRoutes.java:72`,
`A/HostResumeMechanics.java:65`, `A/ContainerResumeMechanics.java:60`,
`A/ContainerResumeRunner.java:139`): the rule it holds is the loading's (D5).

What stays, because kept classes call it, by a grep of the working copy on 2026-12-24:

- `SandboxRunSupport.readFinalState` (`:181`), with `B/ContainerRunSupport.java:183-186` and
  `B/ContainerTipReader.java:126-128`. Its one caller, today and after this change, is
  `A/ContainerTerminalDrive.java:116`, which belongs to NG1.
- `AbsentEnvelope.state`. It loses the caller `A/GitResumeRunner.java:167` and keeps
  `A/GitModeRunner.java:164` and `A/GitResumeContinuation.java:185` (NG1, D3).
- `AbsentEnvelope.task`. It loses `A/GitResumeRunner.java:111` and keeps
  `A/TakeFreshClaim.java:116`.
- `TaskStoreGit.readRecordedState` and `readRecordedTask` (`A/port/git/TaskStoreGit.java:70`,
  `:89`), for the readers of D14. The type `RecordedTask` stays as the answer of the second,
  without `stateOrStart`.

`gnomish admit` keeps its own three steps (`A/AdmitCommand.java:75-81`). It opens a branch for
an admission, never loads a run and runs no touchpoint push (NG11).

*Alternatives rejected:* (0) No operation: keep the sequences and share a helper in
`application`. The order of git steps stays in `application`, against G5. (1) One method with a
parameter that says whether a worktree is wanted, and an optional path in the answer. A box
route could then read a path that is not there. Two methods give each route its workplace by
type. (2) Reconcile without a worktree on the host too, and materialize the worktree after the
opening. A worktree an earlier pickup kept would then stand on a tip the reconcile moved under
it. (3) Throw `BranchQuarantineException` inside the adapter. The adapter would then decide
what a shape means for a run, which the core owns.

**D9. What is the library, what is the factory's adapter, and where this change stops.**

*Context:* driven by G6 and the owner's constraint that the git code stays a standalone library.

The library is `gittransfer`, `gitobjects` and the classes of `adapters/git` that know git and
no task: the runner, the ref transaction, the fetch and the push, the locator, the adoption,
the reconciler of the pair. The sibling `model-branch-register-pair` gives those classes two
modules of their own, `gitrun` and `gitpair`. The factory's adapter is the record of a task on
a branch, which that sibling calls the record layer and leaves in `adapters/git`: the two
state mappers, `LifecycleWrite`, both task repositories, `TaskLifecycleCommitWriter`,
`BranchTipFactsReader`, `TipEnvelopeReader`, `BranchStateReader`, `DeliveredBranchReader`, and
the two classes this change adds, `ResumeOpener` and `TaskRunLoad`.

Rules this change keeps:

- `ResumeOpener` and `TaskRunLoad` call the library through entry points that exist. No class
  of the library gains a method, a parameter or an import for them.
- No class of the library gains an import of `domain` or of `app`. `gittransfer` and
  `gitobjects` cannot, by their module dependencies. For `adapters/git`, task 5.8 reports the
  list of files this change edits there, and it is the list of D14.
- The new types of the port (`ResumeOpening`, `LoadedRun`, `TaskBirth`, `HostWorkplace`,
  `CloneWorkplace`) are named in the words of the factory. None is a commit id, a ref name, a
  pair, an ancestry or an origin.

The line with the sibling `model-branch-register-pair`, in both directions. That sibling was
rewritten on 2026-12-24 to hold the whole git library in one change, and its design D10
answers this decision. The two agree.

- From this change to it. This change takes the pair reading as `fix-torn-pair-read` leaves it
  and adds no reading, no relation, no retry loop and no verdict type. It carries the type
  `LocalTaskBranch` in `ResumeOpening.Opened` and in `OpenedRun`, because the cleanup and the
  worktree owner take it today. `LocalTaskBranch` is a type of `application`, a word of the
  port. This change moves no class between packages and adds no module.
- From it to this change. That change models the pair, assigns every class of `adapters/git`
  to one of three layers, and moves the two library layers into the new modules `gitrun` and
  `gitpair`. The library answers with types of its own (`BranchSighting`, `HeadAdoption`,
  `CommitRelation`, `Reconciliation`), and mappers in the record layer turn them into the
  port's types (its design D18). `LocalTaskBranch`, `BranchAdoption` and `BranchLocation` stay
  in `application` with their names and their members. `DivergenceOutcome` is deleted.
  `ResumeOpener` belongs to the record layer. It keeps calling the locator, the adoption, the
  reconciler and the best-effort push in steps 2 to 8, and it then reads their answers through
  those mappers. That change does not alter the two port methods, the four members of
  `ResumeOpening`, the component `LocalTaskBranch` of `Opened` and of `OpenedRun`, or the
  table of D5.

*Alternative rejected:* (0) No line: let this change move the opening's steps into a new
package of the adapter. The split is that sibling's, and two changes moving classes of one
package in sequence pay the rename twice.

**D10. A position answers its stage, and the gate has one query.**

*Context:* driven by FR14, FR15. It takes up register entry O4.

`Position` gains `Optional<String> stage()`: the stage of `AtStage`, the gate's stage of
`AwaitingApproval`, empty at the pipeline end. It gains `Optional<String> runningStage()`: the
stage of `AtStage`, empty otherwise. `TaskState` gains `boolean atGate()`.

| Site | Today | After |
|---|---|---|
| `D/engine/DecisionBuilder.java:78-84` | switch, null at the end | `stage()` |
| `AS/StatusReport.java:187-192`, `AS/TaskSummary.java:104-110`, `AS/MdcEventListener.java:83-86` | switch | `stage()` |
| `A/lease/HeartbeatProgress.java:109-112` | switch, `"(end)"` at the end | `stage().orElse("(end)")` |
| `A/ContainerResumePreparation.java:90-92` | switch | `stage()` |
| `AG/TaskBranchLister.java:178-184` | switch, null at the end | `stage()` |
| `AG/PendingWrite.java:45` | at-stage only | `runningStage()` |
| `B/RunCheckRunContext.java:60-67` | switch, empty at a gate on purpose | `runningStage()` |
| `D/engine/TaskRun.java:109`, `:173`, `:191` | `instanceof` | `state.atGate()` |
| `A/CheckpointApproval.java:72` | `instanceof` | `atGate()` |
| `A/GitResumeRunner.java:173`, `A/ContainerResumeRunner.java:143` | `instanceof` | gone with the ladders (D6) |

The sites that need the gate's name keep their destructuring: `A/CheckpointApproval.java:46`,
`A/ResumeDecisionGuard.java:38` and `D/engine/TaskState.java:312`. The wire mappers and the
renderers that turn a position into a document or into words keep their switches
(`AG/state/StateJsonMapper.java:126-130`, `AS/json/StatusReportJsonMapper.java:86-92`,
`AS/OutcomeLines.java:83-88`, `AS/StatusTextRenderer.java:122-127`), and so do the two engine
switches that act on each arm (`D/engine/Engine.java:118`, `D/engine/EnginePreflight.java:60`).

*Alternative rejected:* (0) Leave the switches: they are exhaustive, so a fourth position
fails the build at each. The compiler cannot say which of the two answers a site meant, so a
fourth position would be answered nine times by hand. No active change adds a position:
`add-signal-transitions` adds a pending signal at a gate and no variant of `Position`. (1) One
query. `RunCheckRunContext` answers "no
stage" at a gate on purpose, so one query would change it or keep a copy.

**D11. The plugin API takes a breaking version.**

*Context:* driven by the Impact section of the proposal.

`:gnomish-plugin-api` exposes `:domain` (`api project(':domain')`), and its compatibility gate
`japicmpApiGate` compares the exposed types with `compat-baseline/`. The published surface
changes in three groups of `tasks.md`:

| Group | Changed or removed | Added |
|---|---|---|
| 2 | the constructor of `TaskRun`; the visibility of six methods of `TaskState`; the components of the four records of `TaskOutcome`, of `StageResult.Passed`, `DecisionTransition.Next.Answered` and `EnginePreflight.Admission.Admitted` where they are exported; the signature of `Engine.run`; `Engine.resumedFrom` | `TaskRun.started` (two forms), `recorded`, `recordedWithoutProgress`, the six round events, `currentVisit()`, `nextRoundNumber()`; `RunRecordFault` |
| 5 | none | `TaskRun.parkOwed()`, `TaskRun.pausedAtGate()` |
| 7 | none | `Position.stage()`, `Position.runningStage()`, `TaskState.atGate()` |

The stable requirement "Surface growth is additive and re-baselined" of
`plugin/plugin-api-contract` and the comment at `gnomish-plugin-api/build.gradle:35-39` ask
that `compat-baseline/` is regenerated in the same change as the bump. So one task, 9.3, runs
after the last change of the surface: it follows the one-version rule of the series (design D16 of `model-task-coordination`).
The published interface breaks once for the series, and its version is raised once. The first
change of the series that reaches its task of closing the published interface raises the
version and writes the row in the table "Versioning" of `gnomish-plugin-api/README.md`. A
later change of the series reads the newest row of that table. When the row names a change of
this series, it raises nothing and adds its breaks to that row and to the comment of the
build script. The task then runs `updateApiCompatibilityBaseline`, and then
runs `japicmpApiGate`. This is what design D24 of `model-task-run-aggregate` did. No port of
the plugin API changes. Until task 9.3 the gate is red on purpose, and no per-task
verification of groups 2 to 8 runs it.

*Alternatives rejected:* (0) Keep the old members as deprecated forwarders. The public
constructor is the escape hatch this change closes. (1) Bump and regenerate in group 2, where
the first break lands. The baseline would then miss the members of groups 5 and 7, or be
regenerated three times.

**D12. Glossary text.**

*Context:* driven by FR16. `docs/glossary.md`, context "Pipeline execution", gains:

- **Loaded task run**: a **task run** as one read of one **registered commit** gave it,
  together with the **birth facts** of the task and the denials of interrupted rounds as that
  commit records them. It holds no commit. Type: `LoadedRun`. *Not:* an **opened run**, which
  adds the local branch and the
  workplace of the medium.
- **Opened run**: a **loaded task run** in the hands of one **pickup**: with its local task
  branch and the workplace of the execution medium (a worktree on the host, the run support of
  a box). Type: `OpenedRun`. *Legacy:* "resume bootstrap", in specs written before
  `single-entry-task-run`.
- **Birth facts**: what a task records once, at its creation, and never changes: the base
  commit, the creation time and the base pin. Type: `TaskBirth`. *Not:* part of the **task
  run**.
- **Round event**: what the engine tells the **task run** when a **round** has ended or its
  pending work changed: passed, failed, stopped, consulted, the pipeline ended, pending work.
  The task run records it and answers the next run. *Not:* an `EngineEvent`, which is a
  notification to a listener, nor a lifecycle event, which a lifecycle write lands.
- **Resume opening**: the one operation that makes a task branch ready for a resume and answers
  with the **opened run**, a delivered task, a branch that is no readable run, or no branch. It
  owns the order of the git steps. Type: `ResumeOpening`.

The entry **Task run** gains: "A round event and a lifecycle event are the only ways it changes.
It comes into being when a task is started or when it is rebuilt from a record, and a rebuild
that breaks an invariant is an unreadable branch."

**D13. Sync surfaces.**

Pairs this change touches, by the markers in the code and `docs/sync-pair-registry.md`:

- `TakeResumeBootstrap` and `TakeContainerResumeBootstrap` (markers at both ends): collapsed
  into the shared abstraction `ResumeOpener` (D8). Both classes and both markers go.
- `ResumeBootstrap` and `ContainerResumeBootstrap` (markers at both ends): collapsed into
  `OpenedRun<M>` (D7).
- `GitTaskStore.readRecordedTask` and `ContainerTipReader.readRecordedTask`: an undeclared
  pair. Task 7.4a of `fix-torn-pair-read` put them in place of
  `HostResumeMechanics.readFinalState` and `ContainerTipReader.readStateOrInitial`, which this
  design named before. The comment of the box end names the host end, and neither carries the
  marker. The rule both ends serve, "an absent state file means the start state", has one
  place already, `RecordedTask.stateOrStart`. The box end and that rule are dissolved into
  `TaskRunLoad` (D5). The host end stays for the fresh claim and has no twin left.
- `GitResumeRunner` and `ContainerResumeRunner` (markers at both ends): the claimless
  reconciliation they keep in step moves into the opener, and the ladder into
  `ManualResumeRoute`. What stays mirrored is that each builds its medium's continuation and
  hands it to the route. Task 6.5 rewrites both markers to say that. The pair leaves with NG1.
- `GitResumeContinuation` and `ContainerResumeOutcomes` (markers at both ends): both gain the
  arm `resumeReturned` (D6). The mirrored edit is in scope, and both markers say "five arms".
- `TakeResumeRunner` and `TakeContainerResumeRunner` (markers at both ends): both change their
  signatures by D7 in one task. The markers stand.
- `TakeFreshClaim` and `TakeContainerFreshClaim` (markers at both ends): both start the task
  through `TaskRun.started` and call the changed `createTask` (D3, D4), in one task.
- `GitTaskRepository` and `GitObjectsTaskRepository` (markers at both ends): `createTask`
  changes at both ends in one task (D4). The markers stand.
- `GitAttemptPersistence` and `EnvironmentAttemptPersistence`: not touched (D3).
- The position tokens of the state mapper and the status mapper (registry row): not touched.
  The queries of D10 return names, not tokens.

New parallel implementations: none. `ManualContinuation` and `ResumeMechanics<M>` are shared
abstractions with one strategy per medium, the first preference of
`.claude/rules/manual-sync-pairs.md`. `docs/sync-pair-registry.md` records the three dissolved
pairs in its paragraph of dissolved pairs (task 8.3).

**D14. Single-owner mechanisms.**

| Owner | Value (type) | Requires | Consumers | Old way removed | Enforced by |
|---|---|---|---|---|---|
| `TaskRun`, the round events | `TaskRun` | none: a pure function of the run and the round | `D/engine/StageAttemptLoop.java`, `D/engine/DecisionTransition.java`, `D/engine/Engine.java`, `D/engine/RoundAsk.java`, `D/engine/PendingRound.java` | the six public methods of `TaskState` (D1) | the methods are package-private, which stops every other package. `TaskRunEntryBoundarySpec` in `:bootstrap` stops the engine's own classes: a call of one of the six progress methods outside `TaskRun.java` and `TaskState.java` fails, by the scan of D1. It also bans a call of a round event outside `domain/engine` |
| `TaskRun`, how a run comes into being | `TaskRun` | none | `A/AdHocTaskSynthesizer.java`, `A/take/TrackerTaskSynthesizer.java` (`started`); `A/port/git/TaskRecord.java` for `AG/LifecycleWrite.java`, `AG/BranchTipFactsReader.java`, `AG/BranchStateReader.java` and `AG/DeliveredBranchReader.java` (`recorded`); `AD/engine/InMemoryLifecycleEvents.java` (`recorded`); `AG/TaskRunLoad.java` (`recordedWithoutProgress`) | the public constructor; `ResumedBranch.run`; `BranchStateReader.requireLastEscalation` | the constructor is private. `TaskRunEntryBoundarySpec` holds the list of D2 for `TaskRun.recorded(`, `TaskRun.recordedWithoutProgress(` and `.rebuild(`. `TaskState.atStart(` keeps its allowlist in `InventedStateBoundarySpec`, which loses `A/port/git/RecordedTask.java` and gains nothing in `application` or `bootstrap` |
| `TaskRun`, the view of the current visit and the next round number | `TaskState` and `int`, read at once and not kept | none | `D/engine/StageAttemptLoop.java`, `D/engine/RoundExecution.java`, `D/engine/EnginePreflight.java`, `D/engine/Engine.java` | `Engine.resumedFrom` and its six call sites; `attempts().size()` at `StageAttemptLoop.java:105-106` and `RoundExecution.java:104-107` | `resumedFrom` is private in `TaskRun`; `TaskRunEntryBoundarySpec` bans `startOfStage(` outside `TaskRun` and `TaskState` |
| `TaskRunLoad`, what the registered commit of a branch is to a resume | `ResumeOpening<W>` (sealed) | the `.git` of the factory clone and the task's register. No worktree, no box, no claim | `AG/ResumeOpener.java` alone | `RecordedTask.stateOrStart` and its four callers; `SandboxRunSupport.readRecordedTask` and its bodies in `ContainerRunSupport` and `ContainerTipReader`; the state read of `GitResumeRunner.java:164-167`; the `catch` of `TakeContainerResumeBootstrap.java:76-86` | the sealed answer: a consumer does not compile until it answers four members. `TaskDocumentReadBoundarySpec` lists the surviving readers of the two files in `application` and `bootstrap`, each with its reason and each asserted reached: `A/take/RecordedStateRead.java` (a report that decides nothing), `A/TakeFreshClaim.java`, `A/GitModeRunner.java`, `A/GitResumeContinuation.java`, `A/ContainerTerminalDrive.java` (the drive of NG1). The scan matches declarations too, so the list also holds, with the reason "declaration", `A/port/git/TaskStoreGit.java`, `A/port/run/SandboxRunSupport.java`, `B/ContainerRunSupport.java` and `B/ContainerTipReader.java` |
| `ResumeOpener`, the order of the steps that open a branch for a resume | `ResumeOpening<W>` | the factory clone; origin when it answers; the worktree's index in a worktree opening. It runs under a claim (`take`) and under none (`run --resume`), and a diverged pair with no claim fails closed, as today | `A/ResumeEntry.java` alone, for `A/HostResumeMechanics.java`, `A/ContainerResumeMechanics.java`, `A/GitResumeRunner.java` and `A/ContainerResumeRunner.java`; the decorator `A/serve/RemoteOutageSignalingTaskBranchGit.java` | the three sequences (D8); `ForeignRangeGate`. Exemption: `A/AdmitCommand.java:75-81`, which opens for an admission (NG11) | `ForeignRangeGateBoundarySpec`, rewritten: the literal `resume-start` appears in `ResumeOpener` alone, after the classification. `ResumeEntryBoundarySpec` bans `openInWorktree(` and `openInClone(` outside `ResumeEntry` and the decorator |
| `ManualResumeRefusal`, how a manual resume ends for a branch it cannot continue | a thrown failure, by the table of D5 | none | `A/GitResumeRunner.java`, `A/ContainerResumeRunner.java` for `NotARun`; `A/CompletedResume.java` for an unreadable delivered record | `AbsentEnvelope.task` and `.state` in `GitResumeRunner`; the print and throw at `A/CompletedResume.java:63-67`; the uncaught reads of `ContainerResumeRunner` | the switch over the shape has no `default`. `ManualResumeExitCodeSpec` asserts each row of D5 in both modes (M11). `ResumeEntryBoundarySpec` bans `new BranchShapeRefusedException(` outside `ManualResumeRefusal.java` and `StatusCommand.java` |
| `ManualResumeRoute`, which continuation a manual resume takes | a call of one arm of `ManualContinuation` | none | `A/GitResumeRunner.java`, `A/ContainerResumeRunner.java` | the two ladders (D6) | the switch has no `default`; M7 of the proposal |
| `Position.stage` and `runningStage`; `TaskState.atGate` | `Optional<String>`; `boolean`. The stage name stays the text it is (NG12) | none | the sites of the table in D10 | the nine switches and the six `instanceof` tests of that table | `PositionOwnerBoundarySpec` gains a scan: a `case Position.AtStage` outside the files D10 lists as keeping their switch fails |

Identity specs, on real git repositories:

- `LoadedRunIdentitySpec` (`BT/app/killpoint`, beside `RunStateIdentitySpec`): for a branch in
  each run state, and for a record with no progress, the run state of the loaded run equals the
  run state of the classified shape, through `openInWorktree` and through `openInClone`.
- `OpeningParitySpec` (`AG` tests): for the same branch, `openInWorktree` and `openInClone`
  answer the same member with equal loaded runs, and leave the same refs.

**D15. Deferrals.** The fate of every deferral this change meets is in the proposal, at the end
of "Non-Goals". Two are decisions of this design: NG2 of `model-task-run-aggregate` is taken up
ahead of its condition, which no change meets, on the grounds D1 states, and NG7 of `fix-terminal-receipt-convergence` is deferred again
although its condition is met, for the reason NG7 of the proposal gives.

**D16. One rule edit is the operator's.**

`.claude/rules/manual-sync-pairs.md`, section "Preference order", item 1, names
"`ResumeMechanics<B>`" as the in-repo model of a shared abstraction. After this change the
type is `ResumeMechanics<M>`. The edit replaces `<B>` by `<M>` in that one place. The branch
verifies it by the type itself: `A/ResumeMechanics.java` declares one type parameter named `M`.
`tasks.md` lists the edit under "Operator follow-up".

## Risks / Trade-offs

- [A sound branch breaks one of the two invariants and becomes `Corrupt`] → task 2.1 proves
  the invariants over every run `handle` can reach before the constructor is closed, and the
  kill-point matrix, which holds a branch at every durable step, must stay green.
- [The opener changes the order of a step for one medium without anyone seeing it] →
  `OpeningParitySpec`, the unchanged kill-point matrix, and the step table of D8, which the
  task that writes the opener checks line by line against the three deleted sequences.
- [An outage met inside the opener no longer opens the daemon's condition] →
  `RemoteOutageOpeningSpec` (D8).
- [The manual resume of an aborted run surprises an operator who relied on the refusal] → the
  owner accepted the change, and the operator guide and the release notes say it.
- [The spec doubles that stand on the steps of the opening stop firing] → `locate`, `adopt`,
  `ensureLocalTaskBranch`, `reconcileRemote`, `ensureWorktree`, `classifyShape` and the read of
  the record move inside one method of the adapter, so a double of one of those port methods on
  a resume path is no longer called. About fifty spec sources of `application` and `bootstrap`
  name one of them. Task 5.6 finds them by a command and moves each. The four kill doubles the
  first form of this design named do not stand on a deleted read: `KillAfterResumeStoreGit` and
  `KillingStoreGit` hook the lifecycle write, `CutOffStateReadStore` hooks the read of
  `RecordedStateRead`, which stays, and `AdoptionThrowsAfterBox` hooks `adopt` on the path of a
  fresh task.
- [A script tests exit code 1, 2 or 0 of a manual resume in one of the eight situations] → the
  table of the proposal and the release notes give each code before and after (UX4), and
  `ManualResumeExitCodeSpec` pins every row of D5.
- [The three sites of the second read report a progress that differs from the branch] → task
  3.5 proves the equality before the sites change, and stops when it fails (D3).
- [The change is large and a sibling moves under it] → groups 6 to 8 are separable, and each
  task that changes a signature quotes the signature it expects.
- [`TaskOutcome` keeps two accessors that read like the old pair] → they are reads of the run.
  The pair can no longer be built: the records take a `TaskRun`.

## Migration Plan

No data migrates. The task branch format, the commits and the refs are unchanged. A branch
written before this change loads by the table of D5. The only branches that load differently
are the ones of the eight situations in the proposal, and the release notes list them with
their exit codes (UX4).
